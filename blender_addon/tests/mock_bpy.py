"""Realistic in-memory Blender 5.3.1 mock enforcing API breaking-change rules."""

from __future__ import annotations

import contextlib
import struct
import sys
import types
import zlib
from pathlib import Path
from typing import Any, Callable


def make_minimal_png(width: int = 2, height: int = 2) -> bytes:
    """Create a valid minimal RGBA PNG byte sequence using pure stdlib."""
    def _chunk(ctype: bytes, data: bytes) -> bytes:
        crc = zlib.crc32(ctype + data) & 0xFFFFFFFF
        return struct.pack(">I", len(data)) + ctype + data + struct.pack(">I", crc)

    raw_rows = b"".join(b"\x00" + (b"\x14\x73\xe6\xff" * width) for _ in range(height))
    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + _chunk(b"IHDR", ihdr)
        + _chunk(b"IDAT", zlib.compress(raw_rows))
        + _chunk(b"IEND", b"")
    )


class _MockNamedList(list):
    """List subclass supporting .get(name) and .remove(item) like bpy collections."""

    def get(self, name: str, default: Any = None) -> Any:
        for item in self:
            if getattr(item, "name", None) == name:
                return item
        return default

    def __contains__(self, item: object) -> bool:
        if isinstance(item, str):
            return any(getattr(x, "name", None) == item for x in self)
        return super().__contains__(item)

    def remove(self, item: Any, do_unlink: bool = False) -> None:  # noqa: ARG002
        super().remove(item)

    def link(self, item: Any) -> None:
        if item not in self:
            self.append(item)

    def unlink(self, item: Any) -> None:
        if item in self:
            super().remove(item)


class _MockSocket:
    def __init__(self, name: str, default_value: Any) -> None:
        self.name = name
        self.default_value = default_value


class _MockSocketMap(dict):
    def __iter__(self):
        return iter(self.values())


class _MockNode:
    def __init__(self, name: str, node_type: str) -> None:
        self.name = name
        self.type = node_type
        self.inputs = _MockSocketMap()
        if node_type == "BSDF_PRINCIPLED":
            self.inputs["Base Color"] = _MockSocket("Base Color", (0.8, 0.8, 0.8, 1.0))
            self.inputs["Metallic"] = _MockSocket("Metallic", 0.0)
            self.inputs["Roughness"] = _MockSocket("Roughness", 0.5)
            self.inputs["Emission Color"] = _MockSocket("Emission Color", (0.0, 0.0, 0.0, 1.0))
            self.inputs["Emission Strength"] = _MockSocket("Emission Strength", 0.0)
            self.inputs["Alpha"] = _MockSocket("Alpha", 1.0)
            self.inputs["Transmission Weight"] = _MockSocket("Transmission Weight", 0.0)
            self.inputs["IOR"] = _MockSocket("IOR", 1.5)
        elif node_type == "BACKGROUND":
            self.inputs["Color"] = _MockSocket("Color", (0.05, 0.05, 0.05, 1.0))
            self.inputs["Strength"] = _MockSocket("Strength", 1.0)


class _MockNodeCollection(_MockNamedList):
    def new(self, node_type_id: str) -> _MockNode:
        mapping = {
            "ShaderNodeBsdfPrincipled": ("Principled BSDF", "BSDF_PRINCIPLED"),
            "ShaderNodeBackground": ("Background", "BACKGROUND"),
        }
        name, ntype = mapping.get(node_type_id, (node_type_id, node_type_id))
        node = _MockNode(name, ntype)
        self.append(node)
        return node


class _MockNodeTree:
    def __init__(self, default_nodes: list[_MockNode]) -> None:
        self.nodes = _MockNodeCollection(default_nodes)


class _MockMaterial:
    def __init__(self, name: str) -> None:
        self.name = name
        self.node_tree = _MockNodeTree([_MockNode("Principled BSDF", "BSDF_PRINCIPLED")])

    def __setattr__(self, name: str, value: Any) -> None:
        if name == "use_nodes":
            raise RuntimeError("Blender 5.3.1 violation: Material.use_nodes is deprecated!")
        super().__setattr__(name, value)


class _MockWorld:
    def __init__(self, name: str = "World") -> None:
        self.name = name
        self.node_tree = _MockNodeTree([_MockNode("Background", "BACKGROUND")])

    def __setattr__(self, name: str, value: Any) -> None:
        if name == "use_nodes":
            raise RuntimeError("Blender 5.3.1 violation: World.use_nodes is deprecated!")
        super().__setattr__(name, value)


class _MockModifier:
    def __init__(self, name: str, mod_type: str) -> None:
        self.name = name
        self.type = mod_type
        self.levels = 1
        self.render_levels = 2
        self.width = 0.05
        self.segments = 2
        self.thickness = 0.02


class _MockModifierCollection(_MockNamedList):
    def new(self, name: str, type: str) -> _MockModifier:  # noqa: A002
        mod = _MockModifier(name, type)
        self.append(mod)
        return mod


class _MockMeshData:
    def __init__(self, name: str) -> None:
        self.name = name
        self.users = 1
        self.vertices = [object()] * 8
        self.edges = [object()] * 12
        self.polygons = [object()] * 6
        self.materials: list[Any] = []

    def copy(self) -> _MockMeshData:
        c = _MockMeshData(f"{self.name}.copy")
        c.materials = list(self.materials)
        return c


class _MockLightData:
    def __init__(self, name: str, type: str = "POINT") -> None:  # noqa: A002
        self.name = name
        self.type = type
        self.energy = 100.0
        self.color = (1.0, 1.0, 1.0)
        self.size = 1.0
        self.users = 1

    def copy(self) -> _MockLightData:
        c = _MockLightData(f"{self.name}.copy", self.type)
        c.energy = self.energy
        c.color = self.color
        c.size = self.size
        return c


class _MockDOF:
    def __init__(self) -> None:
        self.use_dof = False
        self.aperture_fstop = 2.8


class _MockCameraData:
    def __init__(self, name: str) -> None:
        self.name = name
        self.lens = 50.0
        self.clip_start = 0.1
        self.clip_end = 1000.0
        self.dof = _MockDOF()
        self.users = 1

    def copy(self) -> _MockCameraData:
        c = _MockCameraData(f"{self.name}.copy")
        c.lens = self.lens
        return c


class _MockBone:
    def __init__(self, name: str) -> None:
        self.name = name
        self.head = (0.0, 0.0, 0.0)
        self.tail = (0.0, 0.0, 1.0)
        self.parent: _MockBone | None = None
        self.location = (0.0, 0.0, 0.0)
        self.rotation_euler = (0.0, 0.0, 0.0)
        self.rotation_mode = "XYZ"
        self.scale = (1.0, 1.0, 1.0)


class _MockBoneCollection(_MockNamedList):
    def new(self, name: str) -> _MockBone:
        b = _MockBone(name)
        self.append(b)
        return b


class _MockPose:
    def __init__(self, arm_data: _MockArmatureData) -> None:
        self._arm_data = arm_data

    @property
    def bones(self) -> _MockNamedList:
        return self._arm_data.bones


class _MockArmatureData:
    def __init__(self, name: str) -> None:
        self.name = name
        self.bones = _MockBoneCollection()
        self.edit_bones = self.bones
        self.users = 1

    def copy(self) -> _MockArmatureData:
        c = _MockArmatureData(f"{self.name}.copy")
        for b in self.bones:
            c.bones.append(_MockBone(b.name))
        return c


class _MockKeyframePoint:
    def __init__(self, frame: int) -> None:
        self.co = (float(frame), 0.0)
        self.interpolation = "BEZIER"


class _MockFCurve:
    def __init__(self, data_path: str) -> None:
        self.data_path = data_path
        self.keyframe_points: list[_MockKeyframePoint] = []


class _MockChannelbag:
    def __init__(self) -> None:
        self.fcurves: list[_MockFCurve] = []


class _MockActionSlot:
    def __init__(self, identifier: str) -> None:
        self.identifier = identifier
        self.name = identifier


class _MockAction:
    """Blender 5.3.1 layered Action (NO direct .fcurves attribute)."""

    def __init__(self, name: str) -> None:
        self.name = name
        self.slots: list[_MockActionSlot] = [_MockActionSlot("OBSlot")]
        self._channelbags: dict[str, _MockChannelbag] = {"OBSlot": _MockChannelbag()}


class _MockAnimData:
    def __init__(self) -> None:
        self.action: _MockAction | None = None
        self.action_slot: _MockActionSlot | None = None


class _MockObject:
    def __init__(self, name: str, obj_type: str, data: Any) -> None:
        self.name = name
        self.type = obj_type
        self.data = data
        self.location = (0.0, 0.0, 0.0)
        self.rotation_euler = (0.0, 0.0, 0.0)
        self.scale = (1.0, 1.0, 1.0)
        self.mode = "OBJECT"
        self.hide_viewport = False
        self.modifiers = _MockModifierCollection()
        self.animation_data = _MockAnimData()
        self.users_collection: list[Any] = []
        self.parent: Any = None
        self.parent_type: str = ""
        self._selected = False
        self.bound_box = [
            (-1.0, -1.0, -1.0),
            (1.0, -1.0, -1.0),
            (1.0, 1.0, -1.0),
            (-1.0, 1.0, -1.0),
            (-1.0, -1.0, 1.0),
            (1.0, -1.0, 1.0),
            (1.0, 1.0, 1.0),
            (-1.0, 1.0, 1.0),
        ]
        if obj_type == "ARMATURE":
            self.pose = _MockPose(data)

    def select_set(self, state: bool) -> None:
        self._selected = bool(state)

    def copy(self) -> _MockObject:
        c = _MockObject(f"{self.name}.copy", self.type, self.data)
        c.location = tuple(self.location)
        c.rotation_euler = tuple(self.rotation_euler)
        c.scale = tuple(self.scale)
        bpy_mod = sys.modules.get("bpy")
        if bpy_mod is not None and hasattr(bpy_mod, "data"):
            bpy_mod.data.objects.append(c)
        return c

    def keyframe_insert(self, data_path: str, frame: int) -> bool:
        if self.animation_data.action is None:
            action = _MockAction(f"{self.name}Action")
            self.animation_data.action = action
            self.animation_data.action_slot = action.slots[0]
        bag = self.animation_data.action._channelbags[self.animation_data.action_slot.identifier]
        fc = next((f for f in bag.fcurves if f.data_path == data_path), None)
        if fc is None:
            fc = _MockFCurve(data_path)
            bag.fcurves.append(fc)
        if not any(int(round(kp.co[0])) == int(frame) for kp in fc.keyframe_points):
            fc.keyframe_points.append(_MockKeyframePoint(frame))
        return True

    def keyframe_delete(self, data_path: str, frame: int) -> bool:
        if self.animation_data.action is None or self.animation_data.action_slot is None:
            raise RuntimeError("No keyframes to delete")
        bag = self.animation_data.action._channelbags[self.animation_data.action_slot.identifier]
        fc = next((f for f in bag.fcurves if f.data_path == data_path), None)
        if fc is None:
            raise RuntimeError(f"No fcurve for {data_path!r}")
        fc.keyframe_points = [kp for kp in fc.keyframe_points if int(round(kp.co[0])) != int(frame)]
        return True


class _MockCollectionObjects(_MockNamedList):
    def __init__(self, col: _MockCollection) -> None:
        super().__init__()
        self._col = col

    def link(self, obj: _MockObject) -> None:
        if obj not in self:
            self.append(obj)
        if self._col not in obj.users_collection:
            obj.users_collection.append(self._col)

    def unlink(self, obj: _MockObject) -> None:
        super().remove(obj)
        if self._col in obj.users_collection:
            obj.users_collection.remove(self._col)


class _MockCollection:
    def __init__(self, name: str) -> None:
        self.name = name
        self.objects = _MockCollectionObjects(self)
        self.children = _MockNamedList()


class _MockImageSettings:
    """Enforces Blender 5.3.1 rule: media_type='VIDEO' MUST precede file_format='FFMPEG'."""

    def __init__(self) -> None:
        self._media_type = "IMAGE"
        self._file_format = "PNG"

    @property
    def media_type(self) -> str:
        return self._media_type

    @media_type.setter
    def media_type(self, value: str) -> None:
        self._media_type = value

    @property
    def file_format(self) -> str:
        return self._file_format

    @file_format.setter
    def file_format(self, value: str) -> None:
        if value == "FFMPEG" and self._media_type != "VIDEO":
            raise RuntimeError(
                "Blender 5.3.1 violation: image_settings.media_type must be 'VIDEO' "
                "BEFORE setting file_format = 'FFMPEG'"
            )
        self._file_format = value


class _MockFFmpegSettings:
    def __init__(self) -> None:
        self.format = "MKV"
        self.codec = "H264"
        self.constant_rate_factor = "MEDIUM"


class _MockRenderSettings:
    def __init__(self) -> None:
        self._engine = "BLENDER_EEVEE"
        self.resolution_x = 1280
        self.resolution_y = 720
        self.fps = 24
        self.filepath = "/tmp/render"
        self.image_settings = _MockImageSettings()
        self.ffmpeg = _MockFFmpegSettings()

    @property
    def engine(self) -> str:
        return self._engine

    @engine.setter
    def engine(self, value: str) -> None:
        if value == "BLENDER_EEVEE_NEXT":
            raise ValueError(
                "Blender 5.3.1 violation: 'BLENDER_EEVEE_NEXT' is invalid; use 'BLENDER_EEVEE'"
            )
        self._engine = value


class _MockEevee:
    taa_render_samples = 64


class _MockCycles:
    samples = 64


class _MockScene:
    def __init__(self) -> None:
        self.name = "Scene"
        self.collection = _MockCollection("Scene Collection")
        self.render = _MockRenderSettings()
        self.eevee = _MockEevee()
        self.cycles = _MockCycles()
        self.world: _MockWorld | None = _MockWorld()
        self.camera: _MockObject | None = None
        self.frame_start = 1
        self.frame_end = 120
        self.frame_current = 1

    def frame_set(self, frame: int) -> None:
        self.frame_current = int(frame)


class _MockDataPool(_MockNamedList):
    def __init__(self, factory: Callable[..., Any], on_remove: Callable[[Any], None] | None = None) -> None:
        super().__init__()
        self._factory = factory
        self._on_remove = on_remove

    def new(self, *args: Any, **kwargs: Any) -> Any:
        item = self._factory(*args, **kwargs)
        self.append(item)
        return item

    def remove(self, item: Any, do_unlink: bool = False) -> None:
        if self._on_remove is not None:
            self._on_remove(item)
        super().remove(item)


class _RnaEnumItem:
    def __init__(self, identifier: str) -> None:
        self.identifier = identifier


class _RnaProp:
    def __init__(
        self,
        identifier: str,
        ptype: str,
        description: str = "",
        default: Any = None,
        array_length: int = 0,
        enum_items: list[str] | None = None,
        hard_min: float | None = None,
        hard_max: float | None = None,
    ) -> None:
        self.identifier = identifier
        self.type = ptype
        self.description = description
        self.default = default
        self.array_length = array_length
        self.enum_items = [_RnaEnumItem(i) for i in (enum_items or [])]
        self.hard_min = hard_min
        self.hard_max = hard_max


class _RnaType:
    def __init__(self, name: str, description: str, properties: list[_RnaProp]) -> None:
        self.name = name
        self.description = description
        self.properties = properties


class _MockOperator:
    def __init__(
        self,
        name: str,
        description: str,
        fn: Callable[..., Any],
        *,
        props: list[_RnaProp] | None = None,
        poll_fn: Callable[[], bool] | None = None,
    ) -> None:
        self._name = name
        self._description = description
        self._fn = fn
        self._props = props or []
        self._poll_fn = poll_fn

    def poll(self) -> bool:
        return self._poll_fn() if self._poll_fn is not None else True

    def get_rna_type(self) -> _RnaType:
        return _RnaType(self._name, self._description, self._props)

    def __call__(self, *args: Any, **kwargs: Any) -> Any:
        if not self.poll():
            raise RuntimeError(f"Operator {self._name} poll() failed")
        return self._fn(*args, **kwargs)


class _MockTimers:
    def __init__(self) -> None:
        self.registered: dict[Callable[[], Any], dict[str, Any]] = {}

    def register(self, fn: Callable[[], Any], first_interval: float = 0.0, persistent: bool = False) -> None:
        self.registered[fn] = {"first_interval": first_interval, "persistent": persistent}

    def unregister(self, fn: Callable[[], Any]) -> None:
        self.registered.pop(fn, None)


class MockBpyEnvironment:
    """Installs realistic fake `bpy` and `bpy_extras.anim_utils` modules into sys.modules."""

    def __init__(self) -> None:
        self.scene = _MockScene()
        self.undo_log: list[str] = []
        self.render_calls: list[dict[str, Any]] = []
        self.timers = _MockTimers()

        def _on_remove_obj(obj: _MockObject) -> None:
            for col in list(obj.users_collection):
                col.objects.unlink(obj)
            if self.scene.camera is obj:
                self.scene.camera = None
            if self.view_layer.objects.active is obj:
                self.view_layer.objects.active = None

        self.data = types.SimpleNamespace(
            objects=_MockDataPool(
                lambda name, object_data=None: _MockObject(
                    name,
                    "LIGHT" if isinstance(object_data, _MockLightData)
                    else "CAMERA" if isinstance(object_data, _MockCameraData)
                    else "ARMATURE" if isinstance(object_data, _MockArmatureData)
                    else "MESH",
                    object_data if object_data is not None else _MockMeshData(name),
                ),
                on_remove=_on_remove_obj,
            ),
            meshes=_MockDataPool(_MockMeshData),
            materials=_MockDataPool(_MockMaterial),
            lights=_MockDataPool(_MockLightData),
            cameras=_MockDataPool(_MockCameraData),
            armatures=_MockDataPool(_MockArmatureData),
            worlds=_MockDataPool(_MockWorld),
            collections=_MockDataPool(_MockCollection),
        )
        self.view_layer = types.SimpleNamespace(objects=types.SimpleNamespace(active=None))
        class _MockContext:
            def __init__(self, scene: _MockScene, view_layer: Any) -> None:
                self.scene = scene
                self.view_layer = view_layer
                self.window_manager = types.SimpleNamespace(windows=[])

            def temp_override(self, **_kw: Any):
                return contextlib.nullcontext()

            @property
            def active_object(self) -> Any:
                return self.view_layer.objects.active

        self.context = _MockContext(self.scene, self.view_layer)

        self.ops = self._build_ops()
        self.handlers = types.SimpleNamespace(render_write=[], render_cancel=[])
        self.app = types.SimpleNamespace(
            version=(5, 3, 1),
            version_string="5.3.1",
            timers=self.timers,
            handlers=self.handlers,
        )
        self.utils = types.SimpleNamespace(user_resource=lambda _kind: str(Path.cwd()))

        self.bpy_module = types.ModuleType("bpy")
        self.bpy_module.data = self.data
        self.bpy_module.context = self.context
        self.bpy_module.ops = self.ops
        self.bpy_module.app = self.app
        self.bpy_module.utils = self.utils

        self.anim_utils_module = types.ModuleType("bpy_extras.anim_utils")

        def action_get_channelbag_for_slot(action: _MockAction, slot: _MockActionSlot) -> _MockChannelbag | None:
            return action._channelbags.get(slot.identifier)

        self.anim_utils_module.action_get_channelbag_for_slot = action_get_channelbag_for_slot
        self.bpy_extras_module = types.ModuleType("bpy_extras")
        self.bpy_extras_module.anim_utils = self.anim_utils_module

    def _add_primitive(self, name: str, location: tuple[float, float, float] = (0.0, 0.0, 0.0), **_kw: Any) -> set[str]:
        mesh = self.data.meshes.new(name)
        obj = _MockObject(name, "MESH", mesh)
        obj.location = tuple(location)
        self.data.objects.append(obj)
        self.scene.collection.objects.link(obj)
        self.view_layer.objects.active = obj
        return {"FINISHED"}

    def _build_ops(self) -> types.SimpleNamespace:
        env = self

        def _write_png_if_requested(write_still: bool) -> None:
            if write_still:
                fp = Path(env.scene.render.filepath)
                fp.parent.mkdir(parents=True, exist_ok=True)
                fp.write_bytes(make_minimal_png(4, 4))

        mesh_ns = types.SimpleNamespace(
            primitive_cube_add=_MockOperator(
                "Add Cube", "Construct a cube mesh",
                lambda size=2.0, location=(0.0, 0.0, 0.0): env._add_primitive("Cube", location=location),
                props=[
                    _RnaProp("size", "FLOAT", "Cube size", default=2.0, hard_min=0.0),
                    _RnaProp("location", "FLOAT", "Location", default=0.0, array_length=3),
                ],
            ),
            primitive_uv_sphere_add=_MockOperator(
                "Add UV Sphere", "Construct a UV sphere mesh",
                lambda radius=1.0, location=(0.0, 0.0, 0.0): env._add_primitive("Sphere", location=location),
            ),
            primitive_ico_sphere_add=_MockOperator(
                "Add Ico Sphere", "Construct an ico sphere mesh",
                lambda radius=1.0, location=(0.0, 0.0, 0.0): env._add_primitive("Icosphere", location=location),
            ),
            primitive_cylinder_add=_MockOperator(
                "Add Cylinder", "Construct a cylinder mesh",
                lambda radius=1.0, depth=2.0, location=(0.0, 0.0, 0.0): env._add_primitive("Cylinder", location=location),
            ),
            primitive_cone_add=_MockOperator(
                "Add Cone", "Construct a cone mesh",
                lambda radius1=1.0, depth=2.0, location=(0.0, 0.0, 0.0): env._add_primitive("Cone", location=location),
            ),
            primitive_torus_add=_MockOperator(
                "Add Torus", "Construct a torus mesh",
                lambda major_radius=1.0, location=(0.0, 0.0, 0.0): env._add_primitive("Torus", location=location),
            ),
            primitive_plane_add=_MockOperator(
                "Add Plane", "Construct a plane mesh",
                lambda size=2.0, location=(0.0, 0.0, 0.0): env._add_primitive("Plane", location=location),
            ),
            primitive_monkey_add=_MockOperator(
                "Add Monkey", "Construct a Suzanne mesh",
                lambda size=2.0, location=(0.0, 0.0, 0.0): env._add_primitive("Suzanne", location=location),
            ),
            extrude_region_move=_MockOperator(
                "Extrude Region", "Extrude selected region",
                lambda **_kw: {"FINISHED"},
                poll_fn=lambda: env.view_layer.objects.active is not None and env.view_layer.objects.active.mode == "EDIT",
            ),
            inset=_MockOperator(
                "Inset Faces", "Inset selected faces",
                lambda **_kw: {"FINISHED"},
                poll_fn=lambda: env.view_layer.objects.active is not None and env.view_layer.objects.active.mode == "EDIT",
            ),
            bevel=_MockOperator(
                "Bevel", "Cut bevel edges (Edit Mode only)",
                lambda **_kw: {"FINISHED"},
                props=[
                    _RnaProp("offset", "FLOAT", "Bevel offset", default=0.1, hard_min=0.0),
                    _RnaProp("segments", "INT", "Segments", default=1, hard_min=1, hard_max=64),
                ],
                poll_fn=lambda: env.view_layer.objects.active is not None and env.view_layer.objects.active.mode == "EDIT",
            ),
            loopcut_slide=_MockOperator(
                "Loop Cut and Slide", "Cut loop",
                lambda **_kw: {"FINISHED"},
                poll_fn=lambda: env.view_layer.objects.active is not None and env.view_layer.objects.active.mode == "EDIT",
            ),
            subdivide=_MockOperator(
                "Subdivide", "Subdivide selected edges",
                lambda **_kw: {"FINISHED"},
                poll_fn=lambda: env.view_layer.objects.active is not None and env.view_layer.objects.active.mode == "EDIT",
            ),
            vertices_smooth=_MockOperator(
                "Smooth Vertices", "Smooth selected vertices",
                lambda **_kw: {"FINISHED"},
                poll_fn=lambda: env.view_layer.objects.active is not None and env.view_layer.objects.active.mode == "EDIT",
            ),
        )

        def _mode_set(mode: str = "OBJECT") -> set[str]:
            if env.view_layer.objects.active is not None:
                env.view_layer.objects.active.mode = mode
            return {"FINISHED"}

        def _modifier_apply(modifier: str) -> set[str]:
            obj = env.view_layer.objects.active
            if obj is not None:
                m = obj.modifiers.get(modifier)
                if m is not None:
                    obj.modifiers.remove(m)
            return {"FINISHED"}

        def _parent_set(type: str = "ARMATURE_AUTO") -> set[str]:  # noqa: A002
            arm = env.view_layer.objects.active
            for o in env.data.objects:
                if o is not arm and o._selected:
                    o.parent = arm
                    o.parent_type = type
            return {"FINISHED"}

        def _select_all(action: str = "DESELECT") -> set[str]:
            state = action == "SELECT"
            for o in env.data.objects:
                o._selected = state
            return {"FINISHED"}

        object_ns = types.SimpleNamespace(
            mode_set=_MockOperator("Set Mode", "Switch interaction mode", _mode_set),
            shade_smooth=_MockOperator("Shade Smooth", "Smooth shade active mesh", lambda: {"FINISHED"}),
            shade_flat=_MockOperator("Shade Flat", "Flat shade active mesh", lambda: {"FINISHED"}),
            modifier_apply=_MockOperator("Apply Modifier", "Apply modifier", _modifier_apply),
            parent_set=_MockOperator("Set Parent", "Set parent", _parent_set),
            select_all=_MockOperator("Select All", "Select or deselect all objects", _select_all),
        )

        ed_ns = types.SimpleNamespace(
            undo_push=_MockOperator("Undo Push", "Record undo step", lambda message="": (env.undo_log.append(message), {"FINISHED"})[1]),
        )

        def _render_fn(animation: bool = False, write_still: bool = False) -> set[str]:
            env.render_calls.append(
                {
                    "animation": animation,
                    "write_still": write_still,
                    "frame": env.scene.frame_current,
                    "frame_start": env.scene.frame_start,
                    "frame_end": env.scene.frame_end,
                    "engine": env.scene.render.engine,
                    "media_type": env.scene.render.image_settings.media_type,
                    "file_format": env.scene.render.image_settings.file_format,
                    "ffmpeg_format": env.scene.render.ffmpeg.format,
                    "ffmpeg_codec": env.scene.render.ffmpeg.codec,
                    "filepath": env.scene.render.filepath,
                }
            )
            if animation:
                img = env.scene.render.image_settings
                ff = env.scene.render.ffmpeg
                if img.media_type != "VIDEO":
                    raise RuntimeError(
                        f"animation=True MP4 render requires media_type='VIDEO', got {img.media_type!r}"
                    )
                if img.file_format != "FFMPEG":
                    raise RuntimeError(
                        f"animation=True MP4 render requires file_format='FFMPEG', got {img.file_format!r}"
                    )
                if ff.format != "MPEG4":
                    raise RuntimeError(
                        f"animation=True MP4 render requires ffmpeg.format='MPEG4', got {ff.format!r}"
                    )
                if ff.codec != "H264":
                    raise RuntimeError(
                        f"animation=True MP4 render requires ffmpeg.codec='H264', got {ff.codec!r}"
                    )
                for f in range(env.scene.frame_start, env.scene.frame_end + 1):
                    env.scene.frame_set(f)
                    for cb in list(env.handlers.render_write):
                        cb(env.scene)
                fp = Path(env.scene.render.filepath)
                fp.parent.mkdir(parents=True, exist_ok=True)
                fp.write_bytes(b"\x00\x00\x00\x18ftypmp42\x00\x00\x00\x00mp42isom")
            elif write_still:
                if env.scene.render.image_settings.media_type == "IMAGE":
                    _write_png_if_requested(True)
                else:
                    fp = Path(env.scene.render.filepath)
                    fp.parent.mkdir(parents=True, exist_ok=True)
                    fp.write_bytes(b"\x00\x00\x00\x18ftypmp42\x00\x00\x00\x00mp42isom")
            return {"FINISHED"}

        render_ns = types.SimpleNamespace(
            render=_MockOperator("Render", "Render scene", _render_fn),
            opengl=_MockOperator(
                "Viewport Render",
                "Capture OpenGL viewport",
                lambda write_still=False: (_write_png_if_requested(write_still), {"FINISHED"})[1],
            ),
        )

        def _write_placeholder(filepath: str, **_kw: Any) -> set[str]:
            fp = Path(filepath)
            fp.parent.mkdir(parents=True, exist_ok=True)
            fp.write_bytes(b"MOCK_EXPORT_DATA")
            return {"FINISHED"}

        wm_ns = types.SimpleNamespace(
            read_factory_settings=_MockOperator(
                "Read Factory Settings", "Reset scene",
                lambda use_empty=False: (env.data.objects.clear(), {"FINISHED"})[1],
            ),
            open_mainfile=_MockOperator("Open Mainfile", "Open .blend", lambda filepath="": {"FINISHED"}),
            save_as_mainfile=_MockOperator("Save As Mainfile", "Save .blend", _write_placeholder),
            obj_import=_MockOperator("Import OBJ", "Import Wavefront OBJ", lambda filepath="": env._add_primitive("ImportedOBJ")),
            obj_export=_MockOperator("Export OBJ", "Export Wavefront OBJ", _write_placeholder),
            usd_import=_MockOperator("Import USD", "Import USD", lambda filepath="": env._add_primitive("ImportedUSD")),
            usd_export=_MockOperator("Export USD", "Export USD", _write_placeholder),
            alembic_import=_MockOperator("Import Alembic", "Import Alembic", lambda filepath="": env._add_primitive("ImportedABC")),
            alembic_export=_MockOperator("Export Alembic", "Export Alembic", _write_placeholder),
        )

        import_scene_ns = types.SimpleNamespace(
            gltf=_MockOperator("Import glTF", "Import GLB/GLTF", lambda filepath="": env._add_primitive("ImportedGLTF")),
            fbx=_MockOperator("Import FBX", "Import FBX", lambda filepath="": env._add_primitive("ImportedFBX")),
        )
        export_scene_ns = types.SimpleNamespace(
            gltf=_MockOperator("Export glTF", "Export GLB/GLTF", _write_placeholder),
            fbx=_MockOperator("Export FBX", "Export FBX", _write_placeholder),
        )

        return types.SimpleNamespace(
            mesh=mesh_ns,
            object=object_ns,
            ed=ed_ns,
            render=render_ns,
            wm=wm_ns,
            import_scene=import_scene_ns,
            export_scene=export_scene_ns,
        )

    def install(self) -> None:
        sys.modules["bpy"] = self.bpy_module
        sys.modules["bpy_extras"] = self.bpy_extras_module
        sys.modules["bpy_extras.anim_utils"] = self.anim_utils_module

    def uninstall(self) -> None:
        for mod_name in ("bpy", "bpy_extras", "bpy_extras.anim_utils"):
            sys.modules.pop(mod_name, None)
