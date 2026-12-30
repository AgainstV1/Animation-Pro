# Animation Pro — Declarative Agent Tool Contract (`AGENTS.md`)

This file is the canonical human- and agent-readable specification for controlling **Animation Pro** via structured `SceneCommand` JSON envelopes. It is automatically cross-checked against `core/scene-protocol/.../ToolCatalog.kt` by unit tests (`ToolCatalogTest`).

---

## 1. Coordinate System & Units

- **Canonical Space**: Right-handed **`+Y`-up** (`+X × +Y = +Z`), `1 unit = 1 meter`.
- **Cameras & Lights**: Emit / look down local **`-Z`**.
- **Blender Z-up Conversion**: Optional import/export preset applies `Rx(-90°)`: `(x, y, z) -> (x, z, -y)` (never swap tangent-space normal map axes naively without rotating tangent basis).
- **Rotations**: `rotationDeg` uses intrinsic/extrinsic XYZ Euler degrees; internal storage uses unit quaternions `[x, y, z, w]` (glTF 2.0 order) with **shortest-arc `slerp`** (`dot < 0` sign flip).
- **Spot Lights (`KHR_lights_punctual`)**: `0 <= innerConeDeg < outerConeDeg <= 90`.

---

## 2. Safety Guardrails (Mandatory)

- **Strictly Declarative**: All mutations — manual UI gestures, Undo/Redo, premade templates, and BYOK AI agent tool calls — pass through `SceneCommandBus` using only the 32 validated tools below.
- **Zero Arbitrary Code Execution**: No embedded Python (`bpy`), no shell/script `exec`, and no raw untrusted GLSL shader strings.
- **Strict JSON Schema Subset**: Tools use only `type`, `properties`, `required`, `enum`, `minimum`, `maximum`, `minItems`, `maxItems`, `items`, and `additionalProperties: false` (no `$ref`, `oneOf`, `anyOf`, `allOf`). Unknown fields and non-finite numbers (`NaN`, `Infinity`) are rejected before touching scene state.
- **Path Traversal Guard**: `save_or_export.filename` must match `^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$` and must not contain `..`, `/`, `\`, `:`, `%2e`, `%2f`, `%5c`, or control characters.
- **Secret Isolation**: BYOK API keys are stored via Android Keystore (`AES/GCM/NoPadding`) + DataStore, excluded from backup, and redacted from all logs, errors, and `.apro` exports.
- **Mobile Budgets**: Subdivision levels capped (viewport `0..3`, render `0..4`), particles capped (`<= 10,000`), mesh segments bounded (`<= 256`), and offline renders support cooperative cancellation.

---

## 3. `SceneCommand` Envelope & `CommandResult` Contract

### Request Envelope
```json
{
  "commandId": "call_01",
  "batchId": "turn_01",
  "source": "manual | ai_agent | template | undo_redo",
  "tool": "<one of the 32 tool names below>",
  "arguments": {}
}
```
- `commandId`: required non-empty trimmed string (`1..64`), no control characters.
- `batchId`: optional string (`1..64`) grouping multi-tool AI turns for atomic rollback (`undo_last`).
- `source`: optional enum (`manual`, `ai_agent`, `template`, `undo_redo`); defaults to `manual` if omitted.
- `tool`: required exact tool name from the 32-tool catalog.
- `arguments`: required JSON object matching that tool's schema (`additionalProperties: false`).

### Response Envelope
```json
{
  "commandId": "call_01",
  "ok": true,
  "tool": "get_scene_summary",
  "code": "OK",
  "message": "Scene summary returned",
  "data": {},
  "warnings": []
}
```

### Exact `ErrorCode` Enum (15 Values)
1. `OK`
2. `INVALID_ARGUMENT`
3. `NOT_FOUND`
4. `DUPLICATE_ID`
5. `PARENT_CYCLE`
6. `SHADER_CYCLE`
7. `CONSTRAINT_CYCLE`
8. `TOPOLOGY_MISMATCH`
9. `POLY_BUDGET_EXCEEDED`
10. `CSG_NON_MANIFOLD`
11. `UNSUPPORTED_TOOL`
12. `CANCELLED`
13. `OUT_OF_MEMORY`
14. `IO_ERROR`
15. `RENDER_ERROR`

> Note: `NO_ACTIVE_CAMERA` is a **warning string** inside `warnings[]`, NOT an `ErrorCode`.

---

## 4. Complete 32-Tool Catalog

All ID strings (`objectId`, `collectionId`, `parentCollectionId`, `materialId`, `lightId`, `cameraId`, `modifierId`, `targetId`, `bindMeshId`, `bone.id`, `parentBoneId`, `boneId`, `poleId`, `batchId`, `commandId`) are non-empty trimmed strings, length `1..64`, with no control characters (`\u0000..\u001F`).

| # | Tool | Kind | Required | Arguments & Constraints |
|---:|---|---|---|---|
| 1 | `get_scene_summary` | Read-only | *(none)* | `includeKeyframes: bool`, `includeMaterials: bool`, `maxObjects: int (1..200)` |
| 2 | `get_object_details` | Read-only | `objectId` | `objectId: string (1..64)` |
| 3 | `get_viewport_snapshot` | Read-only | *(none)* | `includeImage: bool`, `width: int (128..512)` |
| 4 | `clear_scene` | Mutating (destructive) | *(none)* | `keepDefaults: bool` |
| 5 | `create_collection` | Mutating | `name` | `name: string (1..64)`, `parentCollectionId: string (1..64)` |
| 6 | `add_primitive` | Mutating | `primitive` | `primitive: enum(cube\|uv_sphere\|ico_sphere\|cylinder\|cone\|torus\|plane\|capsule\|mascot_head\|text_3d)`, `name: string (1..64)`, `location: num[3]`, `rotationDeg: num[3]`, `scale: num[3]`, `size: num (0.01..100)`, `segments: int (3..256)`, `rings: int (2..128)`, `subdivisions: int (1..5)`, `text: string (1..256)` *(required non-empty for `text_3d`)*, `bevel: num (0..1)`, `collectionId: string (1..64)` |
| 7 | `add_curve` | Mutating | `points` | `points: object[] (2..512)` `{required:[pos], pos:num[3], handleIn?:num[3], handleOut?:num[3]}`, `name: string (1..64)`, `closed: bool`, `resolution: int (2..64)`, `bevelDepth: num (0..5)` |
| 8 | `duplicate_object` | Mutating | `objectId` | `objectId: string (1..64)`, `linkedMesh: bool`, `location: num[3]`, `name: string (1..64)` |
| 9 | `delete_object` | Mutating | `objectId` | `objectId: string (1..64)`, `deleteChildren: bool` *(emits `NO_ACTIVE_CAMERA` warning if sole active camera deleted)* |
| 10 | `reparent_object` | Mutating | `objectId`, `parentId` | `objectId: string (1..64)`, `parentId: string\|null (1..64 when non-null; use null to unparent, not "")`, `keepWorldTransform: bool` |
| 11 | `set_transform` | Mutating | `objectId` | `objectId: string (1..64)`, `location: num[3]`, `rotationDeg: num[3]`, `scale: num[3]` *(require at least one of location/rotationDeg/scale)* |
| 12 | `set_object_flags` | Mutating | `objectId` | `objectId: string (1..64)`, `name: string (1..64)`, `visible: bool`, `locked: bool`, `renderable: bool`, `wireframe: bool` *(require at least one flag/name)* |
| 13 | `edit_mesh_op` | Mutating | `objectId`, `op` | `objectId: string (1..64)`, `op: enum(extrude\|inset\|bevel\|subdivide\|loop_cut\|merge_by_distance\|smooth)`, `faceIds: int[] (0..10000, >=0)`, `edgeIds: int[] (0..10000, >=0)`, `vertexIds: int[] (0..10000, >=0)`, `amount: num (-100..100)`, `segments: int (1..8)`, `distance: num (0..10)` |
| 14 | `add_modifier` | Mutating | `objectId`, `type` | `objectId: string (1..64)`, `type: enum(subsurf\|mirror\|array\|bevel\|solidify\|boolean\|displace\|wave\|smooth\|decimate\|wireframe)`, `params: object` *(see §4.2)*, `viewportEnabled: bool`, `renderEnabled: bool` |
| 15 | `update_modifier` | Mutating | `objectId`, `modifierId`, `action` | `objectId: string (1..64)`, `modifierId: string (1..64)`, `action: enum(update\|move_up\|move_down\|remove\|apply)`, `params: object` *(only when `action == "update"`; see §4.2)*, `viewportEnabled: bool`, `renderEnabled: bool` |
| 16 | `create_or_update_material` | Mutating | `name` | `materialId: string (1..64)`, `name: string (1..64)`, `baseColor: num[4] (0..1)`, `metallic: num (0..1)`, `roughness: num (0..1)`, `ior: num (1..3)`, `specularIorLevel: num (0..1)`, `transmission: num (0..1)`, `coatWeight: num (0..1)`, `coatRoughness: num (0..1)`, `sheenWeight: num (0..1)`, `emissionColor: num[3] (0..1)`, `emissionStrength: num (0..200)`, `alphaMode: enum(OPAQUE\|MASK\|BLEND)`, `alphaCutoff: num (0..1)`, `proceduralTexture: object` `{required:[type,slot], type:enum(checker\|noise\|gradient\|voronoi\|wave), scale?:num(0.01..1000), colorA?:num[4](0..1), colorB?:num[4](0..1), slot:enum(baseColor\|roughness\|metallic\|normal\|emission)}` |
| 17 | `assign_material` | Mutating | `objectId`, `materialId` | `objectId: string (1..64)`, `materialId: string (1..64)`, `slotIndex: int (0..15)` |
| 18 | `unwrap_uv` | Mutating | `objectId`, `projection` | `objectId: string (1..64)`, `projection: enum(box\|planar\|spherical\|cylindrical\|smart_pack)`, `scale: num (0.01..100)`, `margin: num (0..0.2)` |
| 19 | `add_or_update_light` | Mutating | `type` | `lightId: string (1..64)`, `name: string (1..64)`, `type: enum(point\|sun\|spot\|area)`, `location: num[3]`, `rotationDeg: num[3]`, `color: num[3] (0..1)`, `energy: num (0..100000)`, `radius: num (0..100)`, `innerConeDeg: num (0..89)`, `outerConeDeg: num (1..90)`, `castShadows: bool`, `range: num (0.01..10000)` *(when both cones supplied: `innerConeDeg < outerConeDeg`)* |
| 20 | `set_world` | Mutating | `mode` | `mode: enum(solid\|gradient\|procedural_sky\|hdri)`, `color: num[3] (0..1)`, `horizonColor: num[3] (0..1)`, `zenithColor: num[3] (0..1)`, `strength: num (0..50)`, `sunElevationDeg: num (-90..90)`, `sunAzimuthDeg: num (-360..360)`, `turbidity: num (1..10)` |
| 21 | `add_or_update_camera` | Mutating | *(none)* | `cameraId: string (1..64)` *(optional; omit to create)*, `name: string (1..64)`, `location: num[3]`, `rotationDeg: num[3]`, `lookAt: num[3]`, `focalLengthMm: num (10..300)`, `near: num (0.001..10)`, `far: num (1..10000)`, `dofEnabled: bool`, `dofDistance: num (0.01..10000)`, `fStop: num (0.7..32)`, `setActive: bool` *(when both near/far supplied: `far > near`)* |
| 22 | `create_armature` | Mutating | `name`, `bones` | `name: string (1..64)`, `bones: object[] (1..128)` `{required:[id,name,head,tail], id:str(1..64), name:str(1..64), head:num[3], tail:num[3], parentBoneId?:str(1..64)}`, `bindMeshId: string (1..64)`, `ikConstraints: object[] (0..32)` `{required:[boneId,targetId,chainLength], boneId:str(1..64), targetId:str(1..64), chainLength:int(1..16), poleId?:str(1..64)}` *(unique bone IDs, valid parent refs, cycle-free)* |
| 23 | `add_constraint` | Mutating | `objectId`, `type` | `objectId: string (1..64)`, `type: enum(track_to\|copy_location\|copy_rotation\|copy_scale\|follow_path\|limit_transform\|look_at)`, `targetId: string (1..64)` *(required except `limit_transform`)*, `influence: num (0..1)`, `axes: bool[3]`, `min: num[3]`, `max: num[3]` *(if both min/max: `min[i] <= max[i]`)* |
| 24 | `set_timeline` | Mutating | *(none)* | `startFrame: int (0..99999)`, `endFrame: int (1..100000)`, `fps: num (1..120)`, `currentFrame: num (0..100000)`, `loop: bool` *(if both start/end: `endFrame > startFrame`)* |
| 25 | `set_keyframe` | Mutating | `targetId`, `property`, `frame`, `value` | `targetId: string (1..64)`, `property: string (1..160)` *(see §4.3)*, `frame: num (0..100000)`, `value: num[1..4]` *(bare scalar number also accepted for scalar properties)*, `interpolation: enum(CONSTANT\|LINEAR\|BEZIER\|QUAD\|CUBIC\|BACK\|BOUNCE\|ELASTIC)`, `easing: enum(AUTO\|EASE_IN\|EASE_OUT\|EASE_IN_OUT)`, `handleLeft: num[2]`, `handleRight: num[2]` |
| 26 | `delete_keyframes` | Mutating | `targetId` | `targetId: string (1..64)`, `property: string (1..160)`, `frameStart: num (0..100000)`, `frameEnd: num (0..100000)` *(if both supplied: `frameEnd >= frameStart`)* |
| 27 | `configure_physics` | Mutating | `objectId`, `kind` | `objectId: string (1..64)`, `kind: enum(rigid_body\|particles\|cloth\|force_field)`, `config: object` *(see §4.2)* |
| 28 | `bake_physics` | Mutating | *(none)* | `startFrame: int (0..99999)`, `endFrame: int (1..100000)` *(if both supplied: `endFrame > startFrame`)* |
| 29 | `load_template` | Mutating | `templateId` | `templateId: enum(bouncing_ball\|product_turntable\|solar_system\|logo_reveal\|neon_flythrough\|pendulum_physics\|walk_cycle\|particle_fountain)`, `mode: enum(replace\|merge)`, `overrides: object` *(see §4.2)* |
| 30 | `render_scene` | Non-mutating render | `outputType` | `outputType: enum(image_png\|image_jpg\|png_sequence\|video_mp4\|gif)`, `renderer: enum(realtime\|path_trace)`, `width: int (128..3840)`, `height: int (128..2160)`, `samples: int (1..1024)`, `maxBounces: int (1..12)`, `frame: num (0..100000)`, `startFrame: int (0..99999)`, `endFrame: int (1..100000)`, `transparentBg: bool`, `toneMap: enum(ACES\|FILMIC\|LINEAR)`, `denoise: bool` *(if both start/end: `endFrame >= startFrame`)* |
| 31 | `save_or_export` | Non-mutating I/O | `format` | `format: enum(apro\|glb\|gltf\|obj\|stl)`, `filename: string (1..128, path-traversal guarded)`, `convertYUpToZUp: bool` |
| 32 | `undo_last` | History control | *(none)* | `steps: int (1..50)`, `batchId: string (1..64)` *(mutually exclusive; never pushes itself onto Undo)* |

### 4.1 Wire Dialect Notes (`reparent_object.parentId`)
- `OPENAI_COMPAT` & `ANTHROPIC`: `"type": ["string", "null"]`, `additionalProperties: false` on objects.
- `GEMINI_NATIVE`: `"type": "STRING"`, `"nullable": true`, UPPERCASE types, `additionalProperties` stripped.

### 4.2 Polymorphic Flat Object Schemas (`params`, `config`, `overrides`)
- **`add_modifier.params` / `update_modifier.params`** (keyed by `type`):
  - `subsurf`: `levels (int 0..3)`, `renderLevels (int 0..4)`
  - `mirror`: `axes (bool[3])`, `useBisect (bool)`, `mergeThreshold (num 0..1)`, `clipping (bool)`
  - `array`: `count (int 1..500)`, `relativeOffset (num[3])`, `constantOffset (num[3])`, `offsetObjectId (str 1..64)`
  - `bevel`: `width (num 0..10)`, `segments (int 1..8)`, `angleLimitDeg (num 0..180)`
  - `solidify`: `thickness (num -10..10)`, `offset (num -1..1)`, `evenThickness (bool)`
  - `boolean`: `operation (union|difference|intersect)`, `targetObjectId (str 1..64)`, `solver (exact|voxel)`
  - `displace`: `strength (num -100..100)`, `midlevel (num 0..1)`, `textureType (noise|voronoi|wave)`, `scale (num 0.01..100)`
  - `wave`: `amplitude (num -100..100)`, `frequency (num 0.01..100)`, `phase (num -1000..1000)`, `speed (num -100..100)`, `axes (bool[3])`
  - `smooth`: `iterations (int 1..50)`, `factor (num 0..1)`
  - `decimate`: `ratio (num 0.01..1.0)`
  - `wireframe`: `thickness (num 0.001..10)`, `replaceOriginal (bool)`
- **`configure_physics.config`** (keyed by `kind`):
  - `rigid_body`: `mode (static|dynamic|kinematic)`, `shape (box|sphere|capsule|mesh_bounds)`, `mass (num 0.001..10000)`, `restitution (num 0..1)`, `friction (num 0..2)`, `linearDamping (num 0..1)`, `angularDamping (num 0..1)`, `gravity (num[3])`, `initialVelocity (num[3])`
  - `particles`: `emitterShape (point|plane|sphere|mesh_surface)`, `emitRate (num 0..10000)`, `maxParticles (int 1..10000)`, `speed (num 0..200)`, `spreadDeg (num 0..180)`, `lifetimeSec (num 0.05..60)`, `gravity (num[3])`, `drag (num 0..1)`, `seed (int 0..2147483647)`, `sizeStart (num 0.001..10)`, `sizeEnd (num 0..10)`, `colorStart (num[4] 0..1)`, `colorEnd (num[4] 0..1)`
  - `cloth`: `pinnedIndices (int[] 0..4000, >=0)`, `stiffness (num 0..1)`, `damping (num 0..1)`, `iterations (int 1..32)`, `gravity (num[3])`, `wind (num[3])`
  - `force_field`: `fieldType (wind|turbulence|vortex|radial_gravity)`, `strength (num -1000..1000)`, `radius (num 0.01..1000)`, `direction (num[3])`, `noiseScale (num 0.01..100)`
- **`load_template.overrides`**:
  - `text (str 1..128)`, `primaryColor (num[4] 0..1)`, `secondaryColor (num[4] 0..1)`, `accentColor (num[4] 0..1)`, `durationSec (num 0.5..300)`, `fps (num 1..120)`, `speed (num 0.1..10)`, `bounceHeight (num 0.1..50)`, `orbitRadius (num 0.5..100)`, `objectCount (int 1..200)`, `renderer (realtime|path_trace)`, `width (int 128..3840)`, `height (int 128..2160)`, `samples (int 1..1024)`

### 4.3 `set_keyframe.property` Allowlist & `value` Arity
- **Scalars** (bare number `v` OR `[v]`): `fov` (`1..179`), `energy` (`0..100000`), `emissionStrength` (`0..200`), `followPathOffset` (`0..1`), `^shapeKey\.[A-Za-z0-9_.-]{1,64}$` (`0..1`), `^modifier\.[A-Za-z0-9_-]{1,64}\.[A-Za-z][A-Za-z0-9_]{0,63}$` (finite).
- **Vec3** (`[x, y, z]` finite): `location`, `rotationDeg`, `scale`, `^bone\.[A-Za-z0-9_-]{1,64}\.rotationDeg$`.
- **RGBA** (`[r, g, b, a]` each `0..1`): `baseColor`.

---

## 5. Schema Sync Verification

`ToolCatalogTest` in `:core:scene-protocol` validates that all 32 tool names and all 15 `ErrorCode` values in this `AGENTS.md` stay strictly synchronized with `ToolCatalog.kt` and `ErrorCode.kt`. Run:

```bash
./gradlew --no-daemon :core:model:test :core:scene-protocol:test
```
