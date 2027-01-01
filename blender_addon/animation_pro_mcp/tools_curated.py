"""Curated high-level Blender 5.3.1 MCP tools with strict JSON Schemas."""

from __future__ import annotations

import math
import time
from pathlib import Path
from typing import Any, Callable

from .config import McpConfig
from .protocol import tool_result_image, tool_result_text

VALID_PRIMITIVES = (
    "cube",
    "uv_sphere",
    "ico_sphere",
    "cylinder",
    "cone",
    "torus",
    "plane",
    "monkey",
)
VALID_LIGHT_TYPES = ("POINT", "SUN", "SPOT", "AREA")
VALID_MESH_OPS = (
    "extrude",
    "inset",
    "bevel",
    "loop_cut",
    "subdivide",
    "smooth",
    "shade_smooth",
    "shade_flat",
)
VALID_INTERPOLATIONS = ("LINEAR", "BEZIER", "CONSTANT")
VALID_ASSET_FORMATS = ("GLB", "GLTF", "OBJ", "FBX", "USD", "ALEMBIC")


def _require_bpy() -> Any:
    try:
        import bpy  # type: ignore[import-not-found]
    except ImportError as exc:
        raise ImportError(
            "Blender (bpy) is not available: this MCP server is running standalone "
            "without Blender, so this Blender scene tool cannot run here."
        ) from exc

    return bpy


def _vec3(value: Any, default: tuple[float, float, float]) -> tuple[float, float, float]:
    if value is None:
        return default
    if not isinstance(value, (list, tuple)) or len(value) != 3:
        raise ValueError(f"Expected 3-element numeric vector, got {value!r}")
    return (float(value[0]), float(value[1]), float(value[2]))


def _vec4(value: Any, default: tuple[float, float, float, float]) -> tuple[float, float, float, float]:
    if value is None:
        return default
    if not isinstance(value, (list, tuple)):
        raise ValueError(f"Expected 3 or 4-element color vector, got {value!r}")
    if len(value) == 3:
        return (float(value[0]), float(value[1]), float(value[2]), 1.0)
    if len(value) == 4:
        return (float(value[0]), float(value[1]), float(value[2]), float(value[3]))
    raise ValueError(f"Expected 3 or 4-element color vector, got {value!r}")


def _deg_to_rad3(deg: tuple[float, float, float]) -> tuple[float, float, float]:
    return (math.radians(deg[0]), math.radians(deg[1]), math.radians(deg[2]))


def _rad_to_deg3(rad: Any) -> list[float]:
    return [round(math.degrees(float(rad[0])), 4), round(math.degrees(float(rad[1])), 4), round(math.degrees(float(rad[2])), 4)]


def _get_object(bpy: Any, name: str) -> Any:
    obj = bpy.data.objects.get(name)
    if obj is None:
        raise ValueError(f"Object not found: {name!r}")
    return obj


def _get_transform_dict(obj: Any) -> dict[str, Any]:
    loc = getattr(obj, "location", (0.0, 0.0, 0.0))
    rot = getattr(obj, "rotation_euler", (0.0, 0.0, 0.0))
    scale = getattr(obj, "scale", (1.0, 1.0, 1.0))
    return {
        "name": obj.name,
        "type": getattr(obj, "type", "UNKNOWN"),
        "location": [round(float(loc[0]), 6), round(float(loc[1]), 6), round(float(loc[2]), 6)],
        "rotation_deg": _rad_to_deg3(rot),
        "scale": [round(float(scale[0]), 6), round(float(scale[1]), 6), round(float(scale[2]), 6)],
    }


def _get_channelbag_for_obj(bpy: Any, obj: Any) -> tuple[Any | None, Any | None]:
    """Retrieve (channelbag, slot_name) using Blender 5.3.1 layered Actions API."""
    anim = getattr(obj, "animation_data", None)
    if anim is None or getattr(anim, "action", None) is None:
        return None, None
    action = anim.action
    slot = getattr(anim, "action_slot", None)
    try:
        from bpy_extras import anim_utils  # type: ignore[import-not-found]

        if hasattr(anim_utils, "action_get_channelbag_for_slot"):
            if slot is None:
                slots = getattr(action, "slots", None)
                if slots and len(slots) > 0:
                    slot = slots[0]
            if slot is not None:
                bag = anim_utils.action_get_channelbag_for_slot(action, slot)
                return bag, getattr(slot, "identifier", getattr(slot, "name", "default"))
    except ImportError:
        pass
    # Fallback only if bpy_extras.anim_utils is absent in an external stub environment
    if hasattr(action, "fcurves"):
        return action, "legacy"
    return None, None


def _ensure_principled_bsdf(mat: Any) -> Any:
    """Return the Principled BSDF node in mat.node_tree WITHOUT setting deprecated use_nodes."""
    node_tree = getattr(mat, "node_tree", None)
    if node_tree is None:
        raise ValueError(f"Material {mat.name!r} has no node_tree")
    for node in node_tree.nodes:
        if getattr(node, "type", None) == "BSDF_PRINCIPLED" or getattr(node, "name", "") == "Principled BSDF":
            return node
    node = node_tree.nodes.new("ShaderNodeBsdfPrincipled")
    return node


def _set_bsdf_inputs(bsdf: Any, args: dict[str, Any]) -> list[str]:
    updated: list[str] = []
    input_map = {
        "base_color": ("Base Color", lambda v: _vec4(v, (0.8, 0.8, 0.8, 1.0))),
        "metallic": ("Metallic", lambda v: float(v)),
        "roughness": ("Roughness", lambda v: float(v)),
        "emission_color": ("Emission Color", lambda v: _vec4(v, (0.0, 0.0, 0.0, 1.0))),
        "emission_strength": ("Emission Strength", lambda v: float(v)),
        "alpha": ("Alpha", lambda v: float(v)),
        "transmission": ("Transmission Weight", lambda v: float(v)),
        "ior": ("IOR", lambda v: float(v)),
    }
    for arg_key, (socket_name, converter) in input_map.items():
        if arg_key in args and args[arg_key] is not None:
            sock = bsdf.inputs.get(socket_name)
            if sock is None:
                # Try legacy name fallback for transmission
                if socket_name == "Transmission Weight":
                    sock = bsdf.inputs.get("Transmission")
            if sock is None:
                raise ValueError(f"BSDF socket {socket_name!r} not found")
            val = converter(args[arg_key])
            if arg_key in {"metallic", "roughness", "alpha", "transmission"} and not (0.0 <= float(val) <= 1.0):
                raise ValueError(f"{arg_key} must be in [0.0, 1.0], got {val}")
            sock.default_value = val
            updated.append(socket_name)
    return updated


def _move_object_to_collection(bpy: Any, obj: Any, collection_name: str) -> None:
    col = bpy.data.collections.get(collection_name)
    if col is None:
        col = bpy.data.collections.new(collection_name)
        bpy.context.scene.collection.children.link(col)
    for existing in list(getattr(obj, "users_collection", [])):
        if existing != col:
            existing.objects.unlink(obj)
    if obj.name not in col.objects:
        col.objects.link(obj)


# ---------------------------------------------------------------------------
# Tool Handler Implementations (all run on Blender main thread via dispatcher)
# ---------------------------------------------------------------------------

def _scene_create_primitive(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    prim_type = str(args.get("type", "")).lower()
    if prim_type not in VALID_PRIMITIVES:
        raise ValueError(f"Invalid primitive type {prim_type!r}. Valid: {list(VALID_PRIMITIVES)}")

    loc = _vec3(args.get("location"), (0.0, 0.0, 0.0))
    rot_deg = _vec3(args.get("rotation_deg"), (0.0, 0.0, 0.0))
    scale = _vec3(args.get("scale"), (1.0, 1.0, 1.0))
    size = float(args.get("size", 2.0))

    op_map = {
        "cube": lambda: bpy.ops.mesh.primitive_cube_add(size=size, location=loc),
        "uv_sphere": lambda: bpy.ops.mesh.primitive_uv_sphere_add(radius=size / 2.0, location=loc),
        "ico_sphere": lambda: bpy.ops.mesh.primitive_ico_sphere_add(radius=size / 2.0, location=loc),
        "cylinder": lambda: bpy.ops.mesh.primitive_cylinder_add(radius=size / 2.0, depth=size, location=loc),
        "cone": lambda: bpy.ops.mesh.primitive_cone_add(radius1=size / 2.0, depth=size, location=loc),
        "torus": lambda: bpy.ops.mesh.primitive_torus_add(major_radius=size / 2.0, location=loc),
        "plane": lambda: bpy.ops.mesh.primitive_plane_add(size=size, location=loc),
        "monkey": lambda: bpy.ops.mesh.primitive_monkey_add(size=size, location=loc),
    }
    op_map[prim_type]()
    obj = bpy.context.active_object
    if obj is None:
        raise RuntimeError(f"Failed to create primitive {prim_type!r}: no active object")

    if args.get("name"):
        obj.name = str(args["name"])
    obj.location = loc
    obj.rotation_euler = _deg_to_rad3(rot_deg)
    obj.scale = scale

    if args.get("collection"):
        _move_object_to_collection(bpy, obj, str(args["collection"]))

    bounds = getattr(obj, "bound_box", None)
    bounds_list = [[float(c) for c in corner] for corner in bounds] if bounds else []
    return {
        "object_name": obj.name,
        "type": prim_type,
        "location": list(loc),
        "rotation_deg": list(rot_deg),
        "scale": list(scale),
        "bounds": bounds_list,
    }


def _object_transform(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["name"]))
    relative = bool(args.get("relative", False))

    if "location" in args and args["location"] is not None:
        loc = _vec3(args["location"], (0.0, 0.0, 0.0))
        if relative:
            obj.location = (obj.location[0] + loc[0], obj.location[1] + loc[1], obj.location[2] + loc[2])
        else:
            obj.location = loc
    if "rotation_deg" in args and args["rotation_deg"] is not None:
        rot = _deg_to_rad3(_vec3(args["rotation_deg"], (0.0, 0.0, 0.0)))
        if relative:
            obj.rotation_euler = (
                obj.rotation_euler[0] + rot[0],
                obj.rotation_euler[1] + rot[1],
                obj.rotation_euler[2] + rot[2],
            )
        else:
            obj.rotation_euler = rot
    if "scale" in args and args["scale"] is not None:
        scale = _vec3(args["scale"], (1.0, 1.0, 1.0))
        if relative:
            obj.scale = (obj.scale[0] * scale[0], obj.scale[1] * scale[1], obj.scale[2] * scale[2])
        else:
            obj.scale = scale

    return _get_transform_dict(obj)


def _object_delete(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    name = str(args["name"])
    obj = _get_object(bpy, name)
    delete_data = bool(args.get("delete_data", False))
    data = getattr(obj, "data", None)
    bpy.data.objects.remove(obj, do_unlink=True)
    if delete_data and data is not None and getattr(data, "users", 0) == 0:
        for collection_name in ("meshes", "lights", "cameras", "armatures", "curves"):
            pool = getattr(bpy.data, collection_name, None)
            if pool is not None and getattr(data, "name", None) in pool:
                pool.remove(data)
                break
    return {"deleted": name, "delete_data": delete_data}


def _object_duplicate(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    src = _get_object(bpy, str(args["name"]))
    linked = bool(args.get("linked", False))
    dup = src.copy()
    if not linked and getattr(src, "data", None) is not None and hasattr(src.data, "copy"):
        dup.data = src.data.copy()
    if args.get("new_name"):
        dup.name = str(args["new_name"])
    else:
        dup.name = f"{src.name}.copy"
    bpy.context.scene.collection.objects.link(dup)
    bpy.context.view_layer.objects.active = dup
    return {"source": src.name, "new_name": dup.name, "linked": linked}


def _collection_manage(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    action = str(args.get("action", "")).lower()
    col_name = str(args.get("collection", "")).strip()
    if not col_name:
        raise ValueError("collection name is required")
    obj_name = args.get("object_name")

    if action == "create":
        col = bpy.data.collections.get(col_name)
        if col is None:
            col = bpy.data.collections.new(col_name)
            bpy.context.scene.collection.children.link(col)
    elif action == "delete":
        col = bpy.data.collections.get(col_name)
        if col is None:
            raise ValueError(f"Collection not found: {col_name!r}")
        bpy.data.collections.remove(col)
        return {"collection": col_name, "action": "delete", "members": []}
    elif action in {"link", "unlink"}:
        col = bpy.data.collections.get(col_name)
        if col is None:
            raise ValueError(f"Collection not found: {col_name!r}")
        if not obj_name:
            raise ValueError(f"object_name is required for collection action {action!r}")
        obj = _get_object(bpy, str(obj_name))
        if action == "link":
            if obj.name not in col.objects:
                col.objects.link(obj)
        else:
            if obj.name in col.objects:
                col.objects.unlink(obj)
            else:
                raise ValueError(f"Object {obj_name!r} is not in collection {col_name!r}")
    else:
        raise ValueError(f"Invalid action {action!r}. Valid: create, link, unlink, delete")

    members = [o.name for o in col.objects]
    return {"collection": col.name, "action": action, "members": members}


def _mesh_edit_op(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["object_name"]))
    if getattr(obj, "type", None) != "MESH":
        raise ValueError(f"Object {obj.name!r} is not a MESH (got {getattr(obj, 'type', None)!r})")
    op = str(args.get("op", "")).lower()
    if op not in VALID_MESH_OPS:
        raise ValueError(f"Invalid mesh_edit_op {op!r}. Valid: {list(VALID_MESH_OPS)}")
    params = args.get("params") or {}
    if not isinstance(params, dict):
        raise ValueError("params must be an object")

    bpy.context.view_layer.objects.active = obj
    if op == "shade_smooth":
        bpy.ops.object.shade_smooth()
    elif op == "shade_flat":
        bpy.ops.object.shade_flat()
    else:
        prev_mode = getattr(obj, "mode", "OBJECT")
        bpy.ops.object.mode_set(mode="EDIT")
        try:
            if op == "extrude":
                bpy.ops.mesh.extrude_region_move(**params)
            elif op == "inset":
                bpy.ops.mesh.inset(**params)
            elif op == "bevel":
                bpy.ops.mesh.bevel(**params)
            elif op == "loop_cut":
                bpy.ops.mesh.loopcut_slide(**params)
            elif op == "subdivide":
                bpy.ops.mesh.subdivide(**params)
            elif op == "smooth":
                bpy.ops.mesh.vertices_smooth(**params)
        finally:
            bpy.ops.object.mode_set(mode=prev_mode)

    mesh = obj.data
    return {
        "object_name": obj.name,
        "op": op,
        "vertices": len(getattr(mesh, "vertices", [])),
        "edges": len(getattr(mesh, "edges", [])),
        "faces": len(getattr(mesh, "polygons", [])),
    }


def _modifier_add(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["object_name"]))
    mod_type = str(args["modifier_type"]).upper()
    mod_name = str(args.get("modifier_name") or mod_type.title())
    mod = obj.modifiers.new(name=mod_name, type=mod_type)
    props = args.get("properties") or {}
    for k, v in props.items():
        if not hasattr(mod, k):
            raise ValueError(f"Modifier {mod.name!r} ({mod_type}) has no property {k!r}")
        setattr(mod, k, v)
    return {
        "object_name": obj.name,
        "modifier_name": mod.name,
        "modifier_type": mod.type,
        "modifiers": [{"name": m.name, "type": m.type} for m in obj.modifiers],
    }


def _modifier_configure(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["object_name"]))
    mod_name = str(args["modifier_name"])
    mod = obj.modifiers.get(mod_name)
    if mod is None:
        raise ValueError(f"Modifier {mod_name!r} not found on {obj.name!r}")
    props = args.get("properties") or {}
    for k, v in props.items():
        if not hasattr(mod, k):
            raise ValueError(f"Modifier {mod.name!r} has no property {k!r}")
        setattr(mod, k, v)
    return {
        "object_name": obj.name,
        "modifier_name": mod.name,
        "updated": list(props.keys()),
        "modifiers": [{"name": m.name, "type": m.type} for m in obj.modifiers],
    }


def _modifier_apply(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["object_name"]))
    mod_name = str(args["modifier_name"])
    if obj.modifiers.get(mod_name) is None:
        raise ValueError(f"Modifier {mod_name!r} not found on {obj.name!r}")
    bpy.context.view_layer.objects.active = obj
    bpy.ops.object.modifier_apply(modifier=mod_name)
    return {
        "object_name": obj.name,
        "applied": mod_name,
        "modifiers": [{"name": m.name, "type": m.type} for m in obj.modifiers],
    }


def _modifier_remove(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["object_name"]))
    mod_name = str(args["modifier_name"])
    mod = obj.modifiers.get(mod_name)
    if mod is None:
        raise ValueError(f"Modifier {mod_name!r} not found on {obj.name!r}")
    obj.modifiers.remove(mod)
    return {
        "object_name": obj.name,
        "removed": mod_name,
        "modifiers": [{"name": m.name, "type": m.type} for m in obj.modifiers],
    }


def _material_create(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    name = str(args["name"])
    mat = bpy.data.materials.get(name) or bpy.data.materials.new(name=name)
    # Blender 5.3.1: DO NOT set deprecated mat.use_nodes — node_tree exists by default.
    bsdf = _ensure_principled_bsdf(mat)
    updated_sockets = _set_bsdf_inputs(bsdf, args)
    assigned_to = None
    if args.get("object_name"):
        obj = _get_object(bpy, str(args["object_name"]))
        if len(obj.data.materials) == 0:
            obj.data.materials.append(mat)
        else:
            obj.data.materials[0] = mat
        assigned_to = obj.name
    return {"material": mat.name, "assigned_to": assigned_to, "updated_sockets": updated_sockets}


def _material_assign(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    mat_name = str(args["name"])
    mat = bpy.data.materials.get(mat_name)
    if mat is None:
        raise ValueError(f"Material not found: {mat_name!r}")
    obj = _get_object(bpy, str(args["object_name"]))
    slot_index = int(args.get("slot_index", 0))
    while len(obj.data.materials) <= slot_index:
        obj.data.materials.append(None)
    obj.data.materials[slot_index] = mat
    return {"material": mat.name, "assigned_to": obj.name, "slot_index": slot_index}


def _material_set_bsdf(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    mat_name = str(args["name"])
    mat = bpy.data.materials.get(mat_name)
    if mat is None:
        raise ValueError(f"Material not found: {mat_name!r}")
    # Blender 5.3.1: DO NOT touch mat.use_nodes
    bsdf = _ensure_principled_bsdf(mat)
    updated_sockets = _set_bsdf_inputs(bsdf, args)
    return {"material": mat.name, "updated_sockets": updated_sockets}


def _light_create(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    light_type = str(args.get("type", "POINT")).upper()
    if light_type not in VALID_LIGHT_TYPES:
        raise ValueError(f"Invalid light type {light_type!r}. Valid: {list(VALID_LIGHT_TYPES)}")
    name = str(args.get("name") or f"{light_type.title()}Light")
    light_data = bpy.data.lights.new(name=name, type=light_type)
    light_data.energy = float(args.get("energy", 100.0))
    if "color" in args and args["color"] is not None:
        c = _vec4(args["color"], (1.0, 1.0, 1.0, 1.0))
        light_data.color = (c[0], c[1], c[2])
    if "size" in args and args["size"] is not None and hasattr(light_data, "size"):
        light_data.size = float(args["size"])
    obj = bpy.data.objects.new(name=name, object_data=light_data)
    bpy.context.scene.collection.objects.link(obj)
    obj.location = _vec3(args.get("location"), (0.0, 0.0, 4.0))
    obj.rotation_euler = _deg_to_rad3(_vec3(args.get("rotation_deg"), (0.0, 0.0, 0.0)))
    return {
        "name": obj.name,
        "type": light_type,
        "energy": light_data.energy,
        "color": list(light_data.color),
        "location": list(obj.location),
    }


def _light_configure(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["name"]))
    if getattr(obj, "type", None) != "LIGHT":
        raise ValueError(f"Object {obj.name!r} is not a LIGHT")
    ld = obj.data
    if "energy" in args and args["energy"] is not None:
        ld.energy = float(args["energy"])
    if "color" in args and args["color"] is not None:
        c = _vec4(args["color"], (1.0, 1.0, 1.0, 1.0))
        ld.color = (c[0], c[1], c[2])
    if "size" in args and args["size"] is not None and hasattr(ld, "size"):
        ld.size = float(args["size"])
    if "location" in args and args["location"] is not None:
        obj.location = _vec3(args["location"], (0.0, 0.0, 0.0))
    if "rotation_deg" in args and args["rotation_deg"] is not None:
        obj.rotation_euler = _deg_to_rad3(_vec3(args["rotation_deg"], (0.0, 0.0, 0.0)))
    return {
        "name": obj.name,
        "type": ld.type,
        "energy": ld.energy,
        "color": list(ld.color),
        "location": list(obj.location),
    }


def _world_set_background(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    world = bpy.context.scene.world
    if world is None:
        world = bpy.data.worlds.new("World")
        bpy.context.scene.world = world
    # Blender 5.3.1: DO NOT set deprecated world.use_nodes
    bg = world.node_tree.nodes.get("Background")
    if bg is None:
        bg = world.node_tree.nodes.new("ShaderNodeBackground")
    if "color" in args and args["color"] is not None:
        bg.inputs["Color"].default_value = _vec4(args["color"], (0.05, 0.05, 0.05, 1.0))
    if "strength" in args and args["strength"] is not None:
        bg.inputs["Strength"].default_value = float(args["strength"])
    return {
        "world": world.name,
        "color": list(bg.inputs["Color"].default_value),
        "strength": float(bg.inputs["Strength"].default_value),
    }


def _aim_object_at(obj: Any, target: tuple[float, float, float]) -> tuple[float, float, float]:
    dx = target[0] - float(obj.location[0])
    dy = target[1] - float(obj.location[1])
    dz = target[2] - float(obj.location[2])
    horiz = math.hypot(dx, dy)
    pitch = math.atan2(horiz, -dz)
    yaw = math.atan2(dy, dx) - math.pi / 2.0
    euler = (pitch, 0.0, yaw)
    obj.rotation_euler = euler
    return euler


def _camera_create(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    name = str(args.get("name") or "Camera")
    cam_data = bpy.data.cameras.new(name=name)
    cam_data.lens = float(args.get("lens_mm", 50.0))
    if "fstop" in args and args["fstop"] is not None:
        cam_data.dof.use_dof = True
        cam_data.dof.aperture_fstop = float(args["fstop"])
    if "clip_start" in args and args["clip_start"] is not None:
        cam_data.clip_start = float(args["clip_start"])
    if "clip_end" in args and args["clip_end"] is not None:
        cam_data.clip_end = float(args["clip_end"])

    obj = bpy.data.objects.new(name=name, object_data=cam_data)
    bpy.context.scene.collection.objects.link(obj)
    obj.location = _vec3(args.get("location"), (7.35, -6.92, 4.95))

    if args.get("target_object"):
        tgt = _get_object(bpy, str(args["target_object"]))
        _aim_object_at(obj, tuple(tgt.location))
    elif args.get("target") is not None:
        _aim_object_at(obj, _vec3(args["target"], (0.0, 0.0, 0.0)))

    set_active = bool(args.get("set_active", True))
    if set_active:
        bpy.context.scene.camera = obj
    return {
        "camera": obj.name,
        "active": bpy.context.scene.camera == obj,
        "lens_mm": cam_data.lens,
        "location": list(obj.location),
    }


def _camera_set_active(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["name"]))
    if getattr(obj, "type", None) != "CAMERA":
        raise ValueError(f"Object {obj.name!r} is not a CAMERA")
    bpy.context.scene.camera = obj
    return {"camera": obj.name, "active": True}


def _camera_aim_at(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["name"]))
    if args.get("target_object"):
        tgt = _get_object(bpy, str(args["target_object"]))
        target_pos = (float(tgt.location[0]), float(tgt.location[1]), float(tgt.location[2]))
    elif args.get("target") is not None:
        target_pos = _vec3(args["target"], (0.0, 0.0, 0.0))
    else:
        raise ValueError("Provide either 'target' [x,y,z] or 'target_object'")
    euler = _aim_object_at(obj, target_pos)
    return {
        "camera": obj.name,
        "target": list(target_pos),
        "rotation_deg": _rad_to_deg3(euler),
    }


def _keyframe_insert(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["object_name"]))
    data_path = str(args["data_path"])
    frame = int(args["frame"])
    interpolation = str(args.get("interpolation", "BEZIER")).upper()
    if interpolation not in VALID_INTERPOLATIONS:
        raise ValueError(
            f"Invalid interpolation {interpolation!r}. Valid: {list(VALID_INTERPOLATIONS)}"
        )
    if not hasattr(obj, data_path):
        raise ValueError(f"Object {obj.name!r} has no animatable property {data_path!r}")

    if "value" in args and args["value"] is not None:
        setattr(obj, data_path, args["value"])

    obj.keyframe_insert(data_path=data_path, frame=frame)

    channelbag, slot_id = _get_channelbag_for_obj(bpy, obj)
    if channelbag is not None and hasattr(channelbag, "fcurves"):
        for fc in channelbag.fcurves:
            if getattr(fc, "data_path", None) == data_path:
                for kp in getattr(fc, "keyframe_points", []):
                    if int(round(kp.co[0])) == frame:
                        kp.interpolation = interpolation

    return {
        "object_name": obj.name,
        "data_path": data_path,
        "frame": frame,
        "interpolation": interpolation,
        "channelbag_slot": slot_id,
    }


def _keyframe_delete(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["object_name"]))
    data_path = str(args["data_path"])
    frame = int(args["frame"])
    obj.keyframe_delete(data_path=data_path, frame=frame)
    return {"object_name": obj.name, "data_path": data_path, "frame": frame, "deleted": True}


def _timeline_configure(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    scene = bpy.context.scene
    if "frame_start" in args and args["frame_start"] is not None:
        scene.frame_start = int(args["frame_start"])
    if "frame_end" in args and args["frame_end"] is not None:
        scene.frame_end = int(args["frame_end"])
    if scene.frame_end < scene.frame_start:
        raise ValueError(
            f"frame_end ({scene.frame_end}) must be >= frame_start ({scene.frame_start})"
        )
    if "fps" in args and args["fps"] is not None:
        scene.render.fps = int(args["fps"])
    if "frame_current" in args and args["frame_current"] is not None:
        scene.frame_set(int(args["frame_current"]))
    return {
        "frame_start": scene.frame_start,
        "frame_end": scene.frame_end,
        "frame_current": scene.frame_current,
        "fps": scene.render.fps,
    }


def _armature_create(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    name = str(args.get("armature_name") or args.get("name") or "Armature")
    arm_data = bpy.data.armatures.new(name=name)
    obj = bpy.data.objects.new(name=name, object_data=arm_data)
    bpy.context.scene.collection.objects.link(obj)
    obj.location = _vec3(args.get("location"), (0.0, 0.0, 0.0))
    return {"armature": obj.name, "bones": [b.name for b in arm_data.bones]}


def _armature_add_bone(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["armature_name"]))
    if getattr(obj, "type", None) != "ARMATURE":
        raise ValueError(f"Object {obj.name!r} is not an ARMATURE")
    bone_name = str(args["bone_name"])
    head = _vec3(args.get("head"), (0.0, 0.0, 0.0))
    tail = _vec3(args.get("tail"), (0.0, 0.0, 1.0))
    parent_name = args.get("parent")

    bpy.context.view_layer.objects.active = obj
    bpy.ops.object.mode_set(mode="EDIT")
    try:
        bone = obj.data.edit_bones.new(bone_name)
        bone.head = head
        bone.tail = tail
        if parent_name:
            parent_bone = obj.data.edit_bones.get(str(parent_name))
            if parent_bone is None:
                raise ValueError(f"Parent bone not found: {parent_name!r}")
            bone.parent = parent_bone
    finally:
        bpy.ops.object.mode_set(mode="OBJECT")

    return {"armature": obj.name, "bone": bone_name, "bones": [b.name for b in obj.data.bones]}


def _armature_parent_with_weights(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    arm = _get_object(bpy, str(args["armature_name"]))
    mesh = _get_object(bpy, str(args["mesh_name"]))
    if getattr(arm, "type", None) != "ARMATURE":
        raise ValueError(f"{arm.name!r} is not an ARMATURE")
    if getattr(mesh, "type", None) != "MESH":
        raise ValueError(f"{mesh.name!r} is not a MESH")
    bpy.ops.object.select_all(action="DESELECT")
    mesh.select_set(True)
    arm.select_set(True)
    bpy.context.view_layer.objects.active = arm
    bpy.ops.object.parent_set(type="ARMATURE_AUTO")
    return {"armature": arm.name, "mesh": mesh.name, "parented": True}


def _pose_bone_transform(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    arm = _get_object(bpy, str(args["armature_name"]))
    if getattr(arm, "type", None) != "ARMATURE":
        raise ValueError(f"{arm.name!r} is not an ARMATURE")
    bone_name = str(args["bone_name"])
    pb = arm.pose.bones.get(bone_name)
    if pb is None:
        raise ValueError(f"Pose bone not found: {bone_name!r} on {arm.name!r}")
    if "location" in args and args["location"] is not None:
        pb.location = _vec3(args["location"], (0.0, 0.0, 0.0))
    if "rotation_deg" in args and args["rotation_deg"] is not None:
        pb.rotation_mode = "XYZ"
        pb.rotation_euler = _deg_to_rad3(_vec3(args["rotation_deg"], (0.0, 0.0, 0.0)))
    if "scale" in args and args["scale"] is not None:
        pb.scale = _vec3(args["scale"], (1.0, 1.0, 1.0))
    return {
        "armature": arm.name,
        "bone": bone_name,
        "location": list(pb.location),
        "rotation_deg": _rad_to_deg3(pb.rotation_euler),
        "scale": list(pb.scale),
    }


def _scene_inspect(_args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    scene = bpy.context.scene
    objects = [_get_transform_dict(o) for o in bpy.data.objects]
    return {
        "scene_name": scene.name,
        "engine": scene.render.engine,
        "frame_start": scene.frame_start,
        "frame_end": scene.frame_end,
        "frame_current": scene.frame_current,
        "fps": scene.render.fps,
        "resolution": [scene.render.resolution_x, scene.render.resolution_y],
        "active_camera": scene.camera.name if scene.camera else None,
        "object_count": len(objects),
        "material_count": len(bpy.data.materials),
        "objects": objects,
    }


def _object_inspect(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    obj = _get_object(bpy, str(args["name"]))
    info = _get_transform_dict(obj)
    info["modifiers"] = [{"name": m.name, "type": m.type} for m in getattr(obj, "modifiers", [])]
    data = getattr(obj, "data", None)
    if getattr(obj, "type", None) == "MESH" and data is not None:
        info["mesh"] = {
            "vertices": len(getattr(data, "vertices", [])),
            "edges": len(getattr(data, "edges", [])),
            "faces": len(getattr(data, "polygons", [])),
            "materials": [m.name for m in getattr(data, "materials", []) if m is not None],
        }
    if args.get("include_keyframes", True):
        bag, slot_id = _get_channelbag_for_obj(bpy, obj)
        fcurves_info = []
        if bag is not None and hasattr(bag, "fcurves"):
            for fc in bag.fcurves:
                fcurves_info.append(
                    {
                        "data_path": fc.data_path,
                        "keyframe_count": len(getattr(fc, "keyframe_points", [])),
                    }
                )
        info["animation"] = {"slot": slot_id, "fcurves": fcurves_info}
    return info


def _material_inspect(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    name = str(args["name"])
    mat = bpy.data.materials.get(name)
    if mat is None:
        raise ValueError(f"Material not found: {name!r}")
    nodes_info = []
    node_tree = getattr(mat, "node_tree", None)
    if node_tree is not None:
        for node in node_tree.nodes:
            inputs = {}
            for sock in getattr(node, "inputs", []):
                val = getattr(sock, "default_value", None)
                if isinstance(val, (tuple, list)):
                    inputs[sock.name] = [float(x) for x in val]
                elif isinstance(val, (int, float, str, bool)):
                    inputs[sock.name] = val
            nodes_info.append({"name": node.name, "type": getattr(node, "type", ""), "inputs": inputs})
    return {"name": mat.name, "nodes": nodes_info}


def _project_new(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    bpy.ops.wm.read_factory_settings(use_empty=bool(args.get("empty", False)))
    return {
        "path": "",
        "blender_version": getattr(bpy.app, "version_string", "5.3.1"),
        "modified": False,
    }


def _project_open(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    path = Path(str(args["path"]))
    if not path.is_file():
        raise ValueError(f".blend file not found: {path}")
    bpy.ops.wm.open_mainfile(filepath=str(path))
    return {
        "path": str(path),
        "blender_version": getattr(bpy.app, "version_string", "5.3.1"),
        "modified": False,
    }


def _project_save(args: dict[str, Any], cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    raw_path = args.get("path")
    if raw_path:
        path = Path(str(raw_path))
    else:
        path = cfg.ensure_output_dir() / "scene.blend"
    path.parent.mkdir(parents=True, exist_ok=True)
    bpy.ops.wm.save_as_mainfile(filepath=str(path), compress=bool(args.get("use_compress", False)))
    return {
        "path": str(path),
        "blender_version": getattr(bpy.app, "version_string", "5.3.1"),
        "modified": False,
    }


def _asset_import(args: dict[str, Any], _cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    fmt = str(args.get("format", "")).upper()
    if fmt not in VALID_ASSET_FORMATS:
        raise ValueError(f"Unsupported format {fmt!r}. Valid: {list(VALID_ASSET_FORMATS)}")
    path = Path(str(args["path"]))
    if not path.is_file():
        raise ValueError(f"Asset file not found: {path}")
    before = {o.name for o in bpy.data.objects}
    if fmt in {"GLB", "GLTF"}:
        bpy.ops.import_scene.gltf(filepath=str(path))
    elif fmt == "OBJ":
        bpy.ops.wm.obj_import(filepath=str(path))
    elif fmt == "FBX":
        bpy.ops.import_scene.fbx(filepath=str(path))
    elif fmt == "USD":
        bpy.ops.wm.usd_import(filepath=str(path))
    elif fmt == "ALEMBIC":
        bpy.ops.wm.alembic_import(filepath=str(path))
    added = [o.name for o in bpy.data.objects if o.name not in before]
    return {"path": str(path), "format": fmt, "bytes": path.stat().st_size, "objects": added}


def _asset_export(args: dict[str, Any], cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    fmt = str(args.get("format", "")).upper()
    if fmt not in VALID_ASSET_FORMATS:
        raise ValueError(f"Unsupported format {fmt!r}. Valid: {list(VALID_ASSET_FORMATS)}")
    raw_path = args.get("path")
    if raw_path:
        path = Path(str(raw_path))
    else:
        ext = "abc" if fmt == "ALEMBIC" else fmt.lower()
        path = cfg.ensure_output_dir() / f"export.{ext}"
    path.parent.mkdir(parents=True, exist_ok=True)
    selected_only = bool(args.get("selected_only", False))
    if fmt in {"GLB", "GLTF"}:
        export_format = "GLB" if fmt == "GLB" else "GLTF_SEPARATE"
        bpy.ops.export_scene.gltf(
            filepath=str(path),
            export_format=export_format,
            use_selection=selected_only,
        )
    elif fmt == "OBJ":
        bpy.ops.wm.obj_export(filepath=str(path), export_selected_objects=selected_only)
    elif fmt == "FBX":
        bpy.ops.export_scene.fbx(filepath=str(path), use_selection=selected_only)
    elif fmt == "USD":
        bpy.ops.wm.usd_export(filepath=str(path), selected_objects_only=selected_only)
    elif fmt == "ALEMBIC":
        bpy.ops.wm.alembic_export(filepath=str(path), selected=selected_only)
    size = path.stat().st_size if path.is_file() else 0
    return {"path": str(path), "format": fmt, "bytes": size, "selected_only": selected_only}


def _viewport_screenshot(args: dict[str, Any], cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    scene = bpy.context.scene
    max_width = int(args.get("max_width", 1024))
    max_height = int(args.get("max_height", 640))
    out_path = cfg.ensure_output_dir() / f"viewport_{int(time.time() * 1000)}.png"

    prev_x = scene.render.resolution_x
    prev_y = scene.render.resolution_y
    prev_fmt = scene.render.image_settings.file_format
    prev_fp = scene.render.filepath

    try:
        scene.render.resolution_x = max_width
        scene.render.resolution_y = max_height
        scene.render.image_settings.file_format = "PNG"
        scene.render.filepath = str(out_path)
        bpy.ops.render.opengl(write_still=True)
    finally:
        scene.render.resolution_x = prev_x
        scene.render.resolution_y = prev_y
        scene.render.image_settings.file_format = prev_fmt
        scene.render.filepath = prev_fp

    if not out_path.is_file():
        raise RuntimeError(f"Viewport screenshot did not produce PNG at {out_path}")
    png_bytes = out_path.read_bytes()
    return tool_result_image(
        png_bytes,
        mime_type="image/png",
        metadata={"width": max_width, "height": max_height, "path": str(out_path), "bytes": len(png_bytes)},
    )


# ---------------------------------------------------------------------------
# Tool Definitions & Registry
# ---------------------------------------------------------------------------

def _schema(props: dict[str, Any], required: list[str] | None = None) -> dict[str, Any]:
    return {
        "type": "object",
        "properties": props,
        "required": required or [],
        "additionalProperties": False,
    }


_VEC3_SCHEMA = {
    "type": "array",
    "items": {"type": "number"},
    "minItems": 3,
    "maxItems": 3,
}
_COLOR_SCHEMA = {
    "type": "array",
    "items": {"type": "number"},
    "minItems": 3,
    "maxItems": 4,
}


CuratedHandler = Callable[[dict[str, Any], McpConfig], Any]

CURATED_TOOL_SPECS: list[tuple[dict[str, Any], CuratedHandler, bool]] = [
    # (tool_definition, handler, push_undo)
    (
        {
            "name": "scene_create_primitive",
            "category": "scene",
            "description": "Create a 3D mesh primitive in the active Blender scene.",
            "inputSchema": _schema(
                {
                    "type": {"type": "string", "enum": list(VALID_PRIMITIVES)},
                    "name": {"type": "string"},
                    "location": _VEC3_SCHEMA,
                    "rotation_deg": _VEC3_SCHEMA,
                    "scale": _VEC3_SCHEMA,
                    "size": {"type": "number", "minimum": 0.001},
                    "collection": {"type": "string"},
                },
                required=["type"],
            ),
        },
        _scene_create_primitive,
        True,
    ),
    (
        {
            "name": "object_transform",
            "category": "scene",
            "description": "Set or apply relative transform (location, rotation_deg, scale) on an object.",
            "inputSchema": _schema(
                {
                    "name": {"type": "string"},
                    "location": _VEC3_SCHEMA,
                    "rotation_deg": _VEC3_SCHEMA,
                    "scale": _VEC3_SCHEMA,
                    "relative": {"type": "boolean"},
                },
                required=["name"],
            ),
        },
        _object_transform,
        True,
    ),
    (
        {
            "name": "object_delete",
            "category": "scene",
            "description": "Delete an object from the scene (optionally deleting orphaned datablock).",
            "inputSchema": _schema(
                {"name": {"type": "string"}, "delete_data": {"type": "boolean"}},
                required=["name"],
            ),
        },
        _object_delete,
        True,
    ),
    (
        {
            "name": "object_duplicate",
            "category": "scene",
            "description": "Duplicate an object (linked or full copy).",
            "inputSchema": _schema(
                {
                    "name": {"type": "string"},
                    "linked": {"type": "boolean"},
                    "new_name": {"type": "string"},
                },
                required=["name"],
            ),
        },
        _object_duplicate,
        True,
    ),
    (
        {
            "name": "collection_manage",
            "category": "scene",
            "description": "Create/delete a collection or link/unlink an object in a collection.",
            "inputSchema": _schema(
                {
                    "action": {"type": "string", "enum": ["create", "link", "unlink", "delete"]},
                    "collection": {"type": "string"},
                    "object_name": {"type": "string"},
                },
                required=["action", "collection"],
            ),
        },
        _collection_manage,
        True,
    ),
    (
        {
            "name": "mesh_edit_op",
            "category": "modeling",
            "description": "Run a high-level modeling operation on a mesh object.",
            "inputSchema": _schema(
                {
                    "object_name": {"type": "string"},
                    "op": {"type": "string", "enum": list(VALID_MESH_OPS)},
                    "params": {"type": "object"},
                },
                required=["object_name", "op"],
            ),
        },
        _mesh_edit_op,
        True,
    ),
    (
        {
            "name": "modifier_add",
            "category": "modifiers",
            "description": "Add a modifier to an object and configure its properties.",
            "inputSchema": _schema(
                {
                    "object_name": {"type": "string"},
                    "modifier_type": {"type": "string"},
                    "modifier_name": {"type": "string"},
                    "properties": {"type": "object"},
                },
                required=["object_name", "modifier_type"],
            ),
        },
        _modifier_add,
        True,
    ),
    (
        {
            "name": "modifier_configure",
            "category": "modifiers",
            "description": "Update properties on an existing modifier.",
            "inputSchema": _schema(
                {
                    "object_name": {"type": "string"},
                    "modifier_name": {"type": "string"},
                    "properties": {"type": "object"},
                },
                required=["object_name", "modifier_name", "properties"],
            ),
        },
        _modifier_configure,
        True,
    ),
    (
        {
            "name": "modifier_apply",
            "category": "modifiers",
            "description": "Apply a modifier destructively on an object.",
            "inputSchema": _schema(
                {"object_name": {"type": "string"}, "modifier_name": {"type": "string"}},
                required=["object_name", "modifier_name"],
            ),
        },
        _modifier_apply,
        True,
    ),
    (
        {
            "name": "modifier_remove",
            "category": "modifiers",
            "description": "Remove a modifier from an object.",
            "inputSchema": _schema(
                {"object_name": {"type": "string"}, "modifier_name": {"type": "string"}},
                required=["object_name", "modifier_name"],
            ),
        },
        _modifier_remove,
        True,
    ),
    (
        {
            "name": "material_create",
            "category": "materials",
            "description": "Create a Principled BSDF PBR material (Blender 5.3.1: no deprecated use_nodes).",
            "inputSchema": _schema(
                {
                    "name": {"type": "string"},
                    "object_name": {"type": "string"},
                    "base_color": _COLOR_SCHEMA,
                    "metallic": {"type": "number", "minimum": 0.0, "maximum": 1.0},
                    "roughness": {"type": "number", "minimum": 0.0, "maximum": 1.0},
                    "emission_color": _COLOR_SCHEMA,
                    "emission_strength": {"type": "number", "minimum": 0.0},
                    "alpha": {"type": "number", "minimum": 0.0, "maximum": 1.0},
                    "transmission": {"type": "number", "minimum": 0.0, "maximum": 1.0},
                    "ior": {"type": "number", "minimum": 1.0},
                },
                required=["name"],
            ),
        },
        _material_create,
        True,
    ),
    (
        {
            "name": "material_assign",
            "category": "materials",
            "description": "Assign an existing material to an object slot.",
            "inputSchema": _schema(
                {
                    "name": {"type": "string"},
                    "object_name": {"type": "string"},
                    "slot_index": {"type": "integer", "minimum": 0},
                },
                required=["name", "object_name"],
            ),
        },
        _material_assign,
        True,
    ),
    (
        {
            "name": "material_set_bsdf",
            "category": "materials",
            "description": "Set Principled BSDF shader properties on an existing material.",
            "inputSchema": _schema(
                {
                    "name": {"type": "string"},
                    "base_color": _COLOR_SCHEMA,
                    "metallic": {"type": "number", "minimum": 0.0, "maximum": 1.0},
                    "roughness": {"type": "number", "minimum": 0.0, "maximum": 1.0},
                    "emission_color": _COLOR_SCHEMA,
                    "emission_strength": {"type": "number", "minimum": 0.0},
                    "alpha": {"type": "number", "minimum": 0.0, "maximum": 1.0},
                    "transmission": {"type": "number", "minimum": 0.0, "maximum": 1.0},
                    "ior": {"type": "number", "minimum": 1.0},
                },
                required=["name"],
            ),
        },
        _material_set_bsdf,
        True,
    ),
    (
        {
            "name": "light_create",
            "category": "lighting",
            "description": "Create a POINT, SUN, SPOT, or AREA light.",
            "inputSchema": _schema(
                {
                    "type": {"type": "string", "enum": list(VALID_LIGHT_TYPES)},
                    "name": {"type": "string"},
                    "location": _VEC3_SCHEMA,
                    "rotation_deg": _VEC3_SCHEMA,
                    "energy": {"type": "number", "minimum": 0.0},
                    "color": _COLOR_SCHEMA,
                    "size": {"type": "number", "minimum": 0.001},
                },
                required=["type"],
            ),
        },
        _light_create,
        True,
    ),
    (
        {
            "name": "light_configure",
            "category": "lighting",
            "description": "Configure energy, color, size, or transform of an existing light.",
            "inputSchema": _schema(
                {
                    "name": {"type": "string"},
                    "energy": {"type": "number", "minimum": 0.0},
                    "color": _COLOR_SCHEMA,
                    "size": {"type": "number", "minimum": 0.001},
                    "location": _VEC3_SCHEMA,
                    "rotation_deg": _VEC3_SCHEMA,
                },
                required=["name"],
            ),
        },
        _light_configure,
        True,
    ),
    (
        {
            "name": "world_set_background",
            "category": "lighting",
            "description": "Set World background shader color and strength (no deprecated use_nodes).",
            "inputSchema": _schema(
                {
                    "color": _COLOR_SCHEMA,
                    "strength": {"type": "number", "minimum": 0.0},
                }
            ),
        },
        _world_set_background,
        True,
    ),
    (
        {
            "name": "camera_create",
            "category": "camera",
            "description": "Create a camera with optional target aim, lens, and DOF settings.",
            "inputSchema": _schema(
                {
                    "name": {"type": "string"},
                    "location": _VEC3_SCHEMA,
                    "target": _VEC3_SCHEMA,
                    "target_object": {"type": "string"},
                    "lens_mm": {"type": "number", "minimum": 1.0},
                    "fstop": {"type": "number", "minimum": 0.1},
                    "clip_start": {"type": "number", "minimum": 0.001},
                    "clip_end": {"type": "number", "minimum": 1.0},
                    "set_active": {"type": "boolean"},
                }
            ),
        },
        _camera_create,
        True,
    ),
    (
        {
            "name": "camera_set_active",
            "category": "camera",
            "description": "Set the active rendering camera for the scene.",
            "inputSchema": _schema({"name": {"type": "string"}}, required=["name"]),
        },
        _camera_set_active,
        True,
    ),
    (
        {
            "name": "camera_aim_at",
            "category": "camera",
            "description": "Point a camera at a 3D coordinate or target object.",
            "inputSchema": _schema(
                {
                    "name": {"type": "string"},
                    "target": _VEC3_SCHEMA,
                    "target_object": {"type": "string"},
                },
                required=["name"],
            ),
        },
        _camera_aim_at,
        True,
    ),
    (
        {
            "name": "keyframe_insert",
            "category": "animation",
            "description": "Insert a keyframe using Blender 5.3.1 layered Actions channelbag API.",
            "inputSchema": _schema(
                {
                    "object_name": {"type": "string"},
                    "data_path": {"type": "string"},
                    "frame": {"type": "integer"},
                    "value": {},
                    "interpolation": {"type": "string", "enum": list(VALID_INTERPOLATIONS)},
                },
                required=["object_name", "data_path", "frame"],
            ),
        },
        _keyframe_insert,
        True,
    ),
    (
        {
            "name": "keyframe_delete",
            "category": "animation",
            "description": "Delete a keyframe on an object property at the given frame.",
            "inputSchema": _schema(
                {
                    "object_name": {"type": "string"},
                    "data_path": {"type": "string"},
                    "frame": {"type": "integer"},
                },
                required=["object_name", "data_path", "frame"],
            ),
        },
        _keyframe_delete,
        True,
    ),
    (
        {
            "name": "timeline_configure",
            "category": "animation",
            "description": "Configure scene frame range, FPS, and current frame.",
            "inputSchema": _schema(
                {
                    "frame_start": {"type": "integer"},
                    "frame_end": {"type": "integer"},
                    "frame_current": {"type": "integer"},
                    "fps": {"type": "integer", "minimum": 1, "maximum": 240},
                }
            ),
        },
        _timeline_configure,
        True,
    ),
    (
        {
            "name": "armature_create",
            "category": "rigging",
            "description": "Create a new armature object.",
            "inputSchema": _schema(
                {
                    "armature_name": {"type": "string"},
                    "name": {"type": "string"},
                    "location": _VEC3_SCHEMA,
                }
            ),
        },
        _armature_create,
        True,
    ),
    (
        {
            "name": "armature_add_bone",
            "category": "rigging",
            "description": "Add a bone to an existing armature with optional parent.",
            "inputSchema": _schema(
                {
                    "armature_name": {"type": "string"},
                    "bone_name": {"type": "string"},
                    "head": _VEC3_SCHEMA,
                    "tail": _VEC3_SCHEMA,
                    "parent": {"type": "string"},
                },
                required=["armature_name", "bone_name"],
            ),
        },
        _armature_add_bone,
        True,
    ),
    (
        {
            "name": "armature_parent_with_weights",
            "category": "rigging",
            "description": "Bind a mesh object to an armature with automatic weights.",
            "inputSchema": _schema(
                {
                    "armature_name": {"type": "string"},
                    "mesh_name": {"type": "string"},
                },
                required=["armature_name", "mesh_name"],
            ),
        },
        _armature_parent_with_weights,
        True,
    ),
    (
        {
            "name": "pose_bone_transform",
            "category": "rigging",
            "description": "Set location, rotation_deg, or scale on a pose bone.",
            "inputSchema": _schema(
                {
                    "armature_name": {"type": "string"},
                    "bone_name": {"type": "string"},
                    "location": _VEC3_SCHEMA,
                    "rotation_deg": _VEC3_SCHEMA,
                    "scale": _VEC3_SCHEMA,
                },
                required=["armature_name", "bone_name"],
            ),
        },
        _pose_bone_transform,
        True,
    ),
    (
        {
            "name": "scene_inspect",
            "category": "introspection",
            "description": "Return a structured summary of the active scene and all objects.",
            "inputSchema": _schema({}),
        },
        _scene_inspect,
        False,
    ),
    (
        {
            "name": "object_inspect",
            "category": "introspection",
            "description": "Inspect transforms, mesh stats, modifiers, and animation curves of an object.",
            "inputSchema": _schema(
                {"name": {"type": "string"}, "include_keyframes": {"type": "boolean"}},
                required=["name"],
            ),
        },
        _object_inspect,
        False,
    ),
    (
        {
            "name": "material_inspect",
            "category": "introspection",
            "description": "Inspect shader nodes and input values of a material.",
            "inputSchema": _schema({"name": {"type": "string"}}, required=["name"]),
        },
        _material_inspect,
        False,
    ),
    (
        {
            "name": "project_new",
            "category": "io",
            "description": "Create a clean new Blender project.",
            "inputSchema": _schema({"empty": {"type": "boolean"}}),
        },
        _project_new,
        False,
    ),
    (
        {
            "name": "project_open",
            "category": "io",
            "description": "Open an existing .blend project file.",
            "inputSchema": _schema({"path": {"type": "string"}}, required=["path"]),
        },
        _project_open,
        False,
    ),
    (
        {
            "name": "project_save",
            "category": "io",
            "description": "Save the current scene to a .blend file.",
            "inputSchema": _schema({"path": {"type": "string"}, "use_compress": {"type": "boolean"}}),
        },
        _project_save,
        False,
    ),
    (
        {
            "name": "asset_import",
            "category": "io",
            "description": "Import a 3D asset (GLB, GLTF, OBJ, FBX, USD, ALEMBIC).",
            "inputSchema": _schema(
                {
                    "format": {"type": "string", "enum": list(VALID_ASSET_FORMATS)},
                    "path": {"type": "string"},
                },
                required=["format", "path"],
            ),
        },
        _asset_import,
        True,
    ),
    (
        {
            "name": "asset_export",
            "category": "io",
            "description": "Export scene or selection (GLB, GLTF, OBJ, FBX, USD, ALEMBIC).",
            "inputSchema": _schema(
                {
                    "format": {"type": "string", "enum": list(VALID_ASSET_FORMATS)},
                    "path": {"type": "string"},
                    "selected_only": {"type": "boolean"},
                },
                required=["format"],
            ),
        },
        _asset_export,
        False,
    ),
    (
        {
            "name": "viewport_screenshot",
            "category": "viewport",
            "description": "Capture the active viewport as PNG and return an MCP image base64 block.",
            "inputSchema": _schema(
                {
                    "max_width": {"type": "integer", "minimum": 16, "maximum": 4096},
                    "max_height": {"type": "integer", "minimum": 16, "maximum": 4096},
                }
            ),
        },
        _viewport_screenshot,
        False,
    ),
]


def get_curated_tool_definitions() -> list[dict[str, Any]]:
    """Return MCP tool definitions for all curated tools."""
    return [spec[0] for spec in CURATED_TOOL_SPECS]


def call_curated_tool(
    name: str,
    arguments: dict[str, Any],
    cfg: McpConfig,
    dispatcher: Any,
) -> dict[str, Any] | None:
    """Execute a curated tool via MainThreadDispatcher, or return None if unknown."""
    for spec, handler, push_undo in CURATED_TOOL_SPECS:
        if spec["name"] == name:
            try:
                result = dispatcher.submit(
                    handler,
                    arguments,
                    cfg,
                    label=name,
                    push_undo=push_undo,
                )
            except Exception as exc:
                # Re-raise JsonRpcError (queue full / timeout) directly
                from .protocol import JsonRpcError

                if isinstance(exc, JsonRpcError):
                    raise
                return tool_result_text({"error": str(exc), "tool": name}, is_error=True)

            if isinstance(result, dict) and "content" in result and "isError" in result:
                return result
            return tool_result_text(result)
    return None
