package com.animationpro.core.protocol

import kotlinx.serialization.json.JsonArray

/**
 * Single source of truth for all **32** declarative `SceneCommand` tools.
 * Cross-checked against `AGENTS.md` by `ToolCatalogTest`.
 */
object ToolCatalog {

    val all: List<ToolSchema> = listOf(
        // 1. get_scene_summary
        ToolSchema(
            name = "get_scene_summary",
            description = "Return a compact summary of the current scene hierarchy, active camera/selection, and timeline state.",
            kind = ToolKind.READ_ONLY,
            properties = linkedMapOf(
                "includeKeyframes" to PropertySchema.bool("Include keyframe summary entries."),
                "includeMaterials" to PropertySchema.bool("Include material summary entries."),
                "maxObjects" to PropertySchema.int("Maximum objects returned (1..200).", minimum = 1, maximum = 200),
            ),
        ),
        // 2. get_object_details
        ToolSchema(
            name = "get_object_details",
            description = "Return transform, hierarchy, flags, modifiers, materials, and keyframes for one object.",
            kind = ToolKind.READ_ONLY,
            required = listOf("objectId"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Target object ID."),
            ),
        ),
        // 3. get_viewport_snapshot
        ToolSchema(
            name = "get_viewport_snapshot",
            description = "Capture a low-resolution preview snapshot of the current 3D viewport.",
            kind = ToolKind.READ_ONLY,
            properties = linkedMapOf(
                "includeImage" to PropertySchema.bool("Include base64-encoded preview image."),
                "width" to PropertySchema.int("Preview width in pixels (128..512).", minimum = 128, maximum = 512),
            ),
        ),
        // 4. clear_scene
        ToolSchema(
            name = "clear_scene",
            description = "Clear all scene objects and collections, optionally recreating default Camera and Sun light.",
            kind = ToolKind.MUTATING,
            isDestructive = true,
            properties = linkedMapOf(
                "keepDefaults" to PropertySchema.bool("Recreate default Camera and Sun light when true."),
            ),
        ),
        // 5. create_collection
        ToolSchema(
            name = "create_collection",
            description = "Create a new outliner collection under the root or specified parent collection.",
            kind = ToolKind.MUTATING,
            required = listOf("name"),
            properties = linkedMapOf(
                "name" to PropertySchema.str("Collection name (1..64).", minLength = 1, maxLength = 64),
                "parentCollectionId" to PropertySchema.id("Optional parent collection ID."),
            ),
        ),
        // 6. add_primitive
        ToolSchema(
            name = "add_primitive",
            description = "Add a procedural 3D mesh primitive to the scene.",
            kind = ToolKind.MUTATING,
            required = listOf("primitive"),
            properties = linkedMapOf(
                "primitive" to PropertySchema.str(
                    "Primitive type.",
                    enumValues = listOf(
                        "cube", "uv_sphere", "ico_sphere", "cylinder", "cone",
                        "torus", "plane", "capsule", "mascot_head", "text_3d",
                    ),
                ),
                "name" to PropertySchema.str("Object name (1..64).", minLength = 1, maxLength = 64),
                "location" to PropertySchema.vec(3, "World/local location [x, y, z] in meters."),
                "rotationDeg" to PropertySchema.vec(3, "XYZ Euler rotation in degrees [rx, ry, rz]."),
                "scale" to PropertySchema.vec(3, "Scale [sx, sy, sz]."),
                "size" to PropertySchema.num("Base primitive size in meters (0.01..100).", 0.01, 100.0),
                "segments" to PropertySchema.int("Radial/width segments (3..256).", minimum = 3, maximum = 256),
                "rings" to PropertySchema.int("Latitude/stack rings (2..128).", minimum = 2, maximum = 128),
                "subdivisions" to PropertySchema.int("Ico sphere subdivision level (1..5).", minimum = 1, maximum = 5),
                "text" to PropertySchema.str("3D text string (required non-empty for text_3d).", minLength = 1, maxLength = 256),
                "bevel" to PropertySchema.num("Bevel amount for text/edges (0..1).", 0.0, 1.0),
                "collectionId" to PropertySchema.id("Destination collection ID."),
            ),
        ),
        // 7. add_curve
        ToolSchema(
            name = "add_curve",
            description = "Add a Bezier/spline curve object from control points.",
            kind = ToolKind.MUTATING,
            required = listOf("points"),
            properties = linkedMapOf(
                "points" to PropertySchema(
                    type = SchemaType.ARRAY,
                    description = "Ordered curve control points (2..512).",
                    minItems = 2,
                    maxItems = 512,
                    items = PropertySchema.obj(
                        required = listOf("pos"),
                        properties = linkedMapOf(
                            "pos" to PropertySchema.vec(3, "Control point position [x, y, z]."),
                            "handleIn" to PropertySchema.vec(3, "Incoming Bezier handle [x, y, z]."),
                            "handleOut" to PropertySchema.vec(3, "Outgoing Bezier handle [x, y, z]."),
                        ),
                    ),
                ),
                "name" to PropertySchema.str("Curve name (1..64).", minLength = 1, maxLength = 64),
                "closed" to PropertySchema.bool("Close curve into a loop."),
                "resolution" to PropertySchema.int("Curve tessellation resolution (2..64).", minimum = 2, maximum = 64),
                "bevelDepth" to PropertySchema.num("Circular tube bevel radius (0..5).", 0.0, 5.0),
            ),
        ),
        // 8. duplicate_object
        ToolSchema(
            name = "duplicate_object",
            description = "Duplicate an existing scene object (shallow linked mesh or deep copy).",
            kind = ToolKind.MUTATING,
            required = listOf("objectId"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Source object ID to duplicate."),
                "linkedMesh" to PropertySchema.bool("Share mesh data block when true."),
                "location" to PropertySchema.vec(3, "Optional location override [x, y, z]."),
                "name" to PropertySchema.str("Optional name override (1..64).", minLength = 1, maxLength = 64),
            ),
        ),
        // 9. delete_object
        ToolSchema(
            name = "delete_object",
            description = "Delete an object from the scene, optionally deleting its descendants.",
            kind = ToolKind.MUTATING,
            required = listOf("objectId"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Object ID to delete."),
                "deleteChildren" to PropertySchema.bool("Delete descendant hierarchy when true; otherwise reparent up."),
            ),
        ),
        // 10. reparent_object
        ToolSchema(
            name = "reparent_object",
            description = "Change an object's parent, or pass null for parentId to unparent to scene root.",
            kind = ToolKind.MUTATING,
            required = listOf("objectId", "parentId"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Child object ID."),
                "parentId" to PropertySchema.id("New parent object ID, or null to unparent to scene root.", nullable = true),
                "keepWorldTransform" to PropertySchema.bool("Preserve world transform when reparenting."),
            ),
        ),
        // 11. set_transform
        ToolSchema(
            name = "set_transform",
            description = "Update an object's local location, rotationDeg, and/or scale (at least one required).",
            kind = ToolKind.MUTATING,
            required = listOf("objectId"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Target object ID."),
                "location" to PropertySchema.vec(3, "Local location [x, y, z] in meters."),
                "rotationDeg" to PropertySchema.vec(3, "Local XYZ Euler rotation in degrees."),
                "scale" to PropertySchema.vec(3, "Local scale [sx, sy, sz]."),
            ),
        ),
        // 12. set_object_flags
        ToolSchema(
            name = "set_object_flags",
            description = "Rename an object or update visibility, lock, renderable, or wireframe flags.",
            kind = ToolKind.MUTATING,
            required = listOf("objectId"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Target object ID."),
                "name" to PropertySchema.str("New object name (1..64).", minLength = 1, maxLength = 64),
                "visible" to PropertySchema.bool("Viewport visibility flag."),
                "locked" to PropertySchema.bool("Selection/edit lock flag."),
                "renderable" to PropertySchema.bool("Include object in offline renders."),
                "wireframe" to PropertySchema.bool("Display object as wireframe."),
            ),
        ),
        // 13. edit_mesh_op
        ToolSchema(
            name = "edit_mesh_op",
            description = "Apply a destructive Edit Mode topology operation to a mesh object.",
            kind = ToolKind.MUTATING,
            required = listOf("objectId", "op"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Target mesh object ID."),
                "op" to PropertySchema.str(
                    "Edit Mode operation.",
                    enumValues = listOf("extrude", "inset", "bevel", "subdivide", "loop_cut", "merge_by_distance", "smooth"),
                ),
                "faceIds" to PropertySchema.intArray(0, 10000, itemMin = 0, description = "Target face indices."),
                "edgeIds" to PropertySchema.intArray(0, 10000, itemMin = 0, description = "Target edge indices."),
                "vertexIds" to PropertySchema.intArray(0, 10000, itemMin = 0, description = "Target vertex indices."),
                "amount" to PropertySchema.num("Operation offset/amount (-100..100).", -100.0, 100.0),
                "segments" to PropertySchema.int("Subdivision/bevel segments (1..8).", minimum = 1, maximum = 8),
                "distance" to PropertySchema.num("Merge distance threshold (0..10).", 0.0, 10.0),
            ),
        ),
        // 14. add_modifier
        ToolSchema(
            name = "add_modifier",
            description = "Append a non-destructive modifier to a mesh object's stack.",
            kind = ToolKind.MUTATING,
            required = listOf("objectId", "type"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Target mesh object ID."),
                "type" to PropertySchema.str("Modifier type.", enumValues = PolymorphicParamSchemas.modifierTypes),
                "params" to PolymorphicParamSchemas.modifierParamsSchema,
                "viewportEnabled" to PropertySchema.bool("Enable modifier in viewport."),
                "renderEnabled" to PropertySchema.bool("Enable modifier in final renders."),
            ),
        ),
        // 15. update_modifier
        ToolSchema(
            name = "update_modifier",
            description = "Update, reorder, remove, or apply an existing modifier on an object.",
            kind = ToolKind.MUTATING,
            required = listOf("objectId", "modifierId", "action"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Target object ID."),
                "modifierId" to PropertySchema.id("Modifier instance ID."),
                "action" to PropertySchema.str(
                    "Stack action.",
                    enumValues = listOf("update", "move_up", "move_down", "remove", "apply"),
                ),
                "params" to PolymorphicParamSchemas.modifierParamsSchema,
                "viewportEnabled" to PropertySchema.bool("Enable modifier in viewport."),
                "renderEnabled" to PropertySchema.bool("Enable modifier in final renders."),
            ),
        ),
        // 16. create_or_update_material
        ToolSchema(
            name = "create_or_update_material",
            description = "Create or update a Principled BSDF material with optional procedural texture slot.",
            kind = ToolKind.MUTATING,
            required = listOf("name"),
            properties = linkedMapOf(
                "materialId" to PropertySchema.id("Existing material ID to update (omit to create)."),
                "name" to PropertySchema.str("Material name (1..64).", minLength = 1, maxLength = 64),
                "baseColor" to PropertySchema.vec(4, "Linear RGBA base color (0..1).", 0.0, 1.0),
                "metallic" to PropertySchema.num("Metallic factor (0..1).", 0.0, 1.0),
                "roughness" to PropertySchema.num("Roughness factor (0..1).", 0.0, 1.0),
                "ior" to PropertySchema.num("Index of refraction (1..3).", 1.0, 3.0),
                "specularIorLevel" to PropertySchema.num("Specular IOR level (0..1).", 0.0, 1.0),
                "transmission" to PropertySchema.num("Transmission weight (0..1).", 0.0, 1.0),
                "coatWeight" to PropertySchema.num("Clearcoat weight (0..1).", 0.0, 1.0),
                "coatRoughness" to PropertySchema.num("Clearcoat roughness (0..1).", 0.0, 1.0),
                "sheenWeight" to PropertySchema.num("Sheen weight (0..1).", 0.0, 1.0),
                "emissionColor" to PropertySchema.vec(3, "Emission RGB color (0..1).", 0.0, 1.0),
                "emissionStrength" to PropertySchema.num("Emission strength (0..200).", 0.0, 200.0),
                "alphaMode" to PropertySchema.str("Alpha blending mode.", enumValues = listOf("OPAQUE", "MASK", "BLEND")),
                "alphaCutoff" to PropertySchema.num("Alpha mask cutoff (0..1).", 0.0, 1.0),
                "proceduralTexture" to PropertySchema.obj(
                    description = "Optional procedural texture wired to a BSDF slot.",
                    required = listOf("type", "slot"),
                    properties = linkedMapOf(
                        "type" to PropertySchema.str(
                            "Procedural texture generator.",
                            enumValues = listOf("checker", "noise", "gradient", "voronoi", "wave"),
                        ),
                        "scale" to PropertySchema.num("Texture frequency scale (0.01..1000).", 0.01, 1000.0),
                        "colorA" to PropertySchema.vec(4, "Primary RGBA color (0..1).", 0.0, 1.0),
                        "colorB" to PropertySchema.vec(4, "Secondary RGBA color (0..1).", 0.0, 1.0),
                        "slot" to PropertySchema.str(
                            "Target BSDF slot.",
                            enumValues = listOf("baseColor", "roughness", "metallic", "normal", "emission"),
                        ),
                    ),
                ),
            ),
        ),
        // 17. assign_material
        ToolSchema(
            name = "assign_material",
            description = "Assign a material to an object material slot.",
            kind = ToolKind.MUTATING,
            required = listOf("objectId", "materialId"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Target mesh object ID."),
                "materialId" to PropertySchema.id("Material ID to assign."),
                "slotIndex" to PropertySchema.int("Material slot index (0..15).", minimum = 0, maximum = 15),
            ),
        ),
        // 18. unwrap_uv
        ToolSchema(
            name = "unwrap_uv",
            description = "Generate UV coordinates for a mesh using the chosen projection mode.",
            kind = ToolKind.MUTATING,
            required = listOf("objectId", "projection"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Target mesh object ID."),
                "projection" to PropertySchema.str(
                    "UV projection method.",
                    enumValues = listOf("box", "planar", "spherical", "cylindrical", "smart_pack"),
                ),
                "scale" to PropertySchema.num("UV scale factor (0.01..100).", 0.01, 100.0),
                "margin" to PropertySchema.num("Island pack margin (0..0.2).", 0.0, 0.2),
            ),
        ),
        // 19. add_or_update_light
        ToolSchema(
            name = "add_or_update_light",
            description = "Create or update a punctual light (point, sun, spot, or area).",
            kind = ToolKind.MUTATING,
            required = listOf("type"),
            properties = linkedMapOf(
                "lightId" to PropertySchema.id("Existing light ID to update (omit to create)."),
                "name" to PropertySchema.str("Light name (1..64).", minLength = 1, maxLength = 64),
                "type" to PropertySchema.str("Light type.", enumValues = listOf("point", "sun", "spot", "area")),
                "location" to PropertySchema.vec(3, "Light location [x, y, z]."),
                "rotationDeg" to PropertySchema.vec(3, "Light XYZ Euler rotation in degrees (emits down local -Z)."),
                "color" to PropertySchema.vec(3, "Linear RGB light color (0..1).", 0.0, 1.0),
                "energy" to PropertySchema.num("Light power/intensity (0..100000).", 0.0, 100000.0),
                "radius" to PropertySchema.num("Emitter radius/size (0..100).", 0.0, 100.0),
                "innerConeDeg" to PropertySchema.num("Spot inner cone angle in degrees (0..89).", 0.0, 89.0),
                "outerConeDeg" to PropertySchema.num("Spot outer cone angle in degrees (1..90).", 1.0, 90.0),
                "castShadows" to PropertySchema.bool("Enable shadow casting."),
                "range" to PropertySchema.num("Punctual light range cutoff (0.01..10000).", 0.01, 10000.0),
            ),
        ),
        // 20. set_world
        ToolSchema(
            name = "set_world",
            description = "Configure the world background / procedural sky environment.",
            kind = ToolKind.MUTATING,
            required = listOf("mode"),
            properties = linkedMapOf(
                "mode" to PropertySchema.str(
                    "World environment mode.",
                    enumValues = listOf("solid", "gradient", "procedural_sky", "hdri"),
                ),
                "color" to PropertySchema.vec(3, "Solid RGB color (0..1).", 0.0, 1.0),
                "horizonColor" to PropertySchema.vec(3, "Gradient horizon RGB color (0..1).", 0.0, 1.0),
                "zenithColor" to PropertySchema.vec(3, "Gradient zenith RGB color (0..1).", 0.0, 1.0),
                "strength" to PropertySchema.num("Environment intensity multiplier (0..50).", 0.0, 50.0),
                "sunElevationDeg" to PropertySchema.num("Procedural sky sun elevation (-90..90).", -90.0, 90.0),
                "sunAzimuthDeg" to PropertySchema.num("Procedural sky sun azimuth (-360..360).", -360.0, 360.0),
                "turbidity" to PropertySchema.num("Atmospheric turbidity (1..10).", 1.0, 10.0),
            ),
        ),
        // 21. add_or_update_camera
        ToolSchema(
            name = "add_or_update_camera",
            description = "Create or update a scene camera (omit cameraId to create a new camera).",
            kind = ToolKind.MUTATING,
            properties = linkedMapOf(
                "cameraId" to PropertySchema.id("Existing camera ID to update (omit to create)."),
                "name" to PropertySchema.str("Camera name (1..64).", minLength = 1, maxLength = 64),
                "location" to PropertySchema.vec(3, "Camera location [x, y, z]."),
                "rotationDeg" to PropertySchema.vec(3, "Camera XYZ Euler rotation in degrees (looks down local -Z)."),
                "lookAt" to PropertySchema.vec(3, "Target world point [x, y, z] for camera orientation."),
                "focalLengthMm" to PropertySchema.num("Lens focal length in mm (10..300).", 10.0, 300.0),
                "near" to PropertySchema.num("Near clip plane (0.001..10).", 0.001, 10.0),
                "far" to PropertySchema.num("Far clip plane (1..10000).", 1.0, 10000.0),
                "dofEnabled" to PropertySchema.bool("Enable depth of field."),
                "dofDistance" to PropertySchema.num("Focus distance in meters (0.01..10000).", 0.01, 10000.0),
                "fStop" to PropertySchema.num("Aperture f-stop (0.7..32).", 0.7, 32.0),
                "setActive" to PropertySchema.bool("Set this camera as the active scene camera."),
            ),
        ),
        // 22. create_armature
        ToolSchema(
            name = "create_armature",
            description = "Create a skeletal armature with optional mesh binding and IK constraints.",
            kind = ToolKind.MUTATING,
            required = listOf("name", "bones"),
            properties = linkedMapOf(
                "name" to PropertySchema.str("Armature name (1..64).", minLength = 1, maxLength = 64),
                "bones" to PropertySchema(
                    type = SchemaType.ARRAY,
                    description = "Bone definitions (1..128).",
                    minItems = 1,
                    maxItems = 128,
                    items = PropertySchema.obj(
                        required = listOf("id", "name", "head", "tail"),
                        properties = linkedMapOf(
                            "id" to PropertySchema.id("Unique bone ID."),
                            "name" to PropertySchema.str("Bone name (1..64).", minLength = 1, maxLength = 64),
                            "head" to PropertySchema.vec(3, "Bone head position [x, y, z]."),
                            "tail" to PropertySchema.vec(3, "Bone tail position [x, y, z]."),
                            "parentBoneId" to PropertySchema.id("Optional parent bone ID."),
                        ),
                    ),
                ),
                "bindMeshId" to PropertySchema.id("Optional mesh object ID to skin."),
                "ikConstraints" to PropertySchema(
                    type = SchemaType.ARRAY,
                    description = "Optional IK chains (0..32).",
                    minItems = 0,
                    maxItems = 32,
                    items = PropertySchema.obj(
                        required = listOf("boneId", "targetId", "chainLength"),
                        properties = linkedMapOf(
                            "boneId" to PropertySchema.id("Tip bone ID."),
                            "targetId" to PropertySchema.id("Target object ID."),
                            "chainLength" to PropertySchema.int("IK chain length (1..16).", minimum = 1, maximum = 16),
                            "poleId" to PropertySchema.id("Optional pole target object ID."),
                        ),
                    ),
                ),
            ),
        ),
        // 23. add_constraint
        ToolSchema(
            name = "add_constraint",
            description = "Add an object constraint (track_to, copy TRS, follow_path, limit_transform, or look_at).",
            kind = ToolKind.MUTATING,
            required = listOf("objectId", "type"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Constrained object ID."),
                "type" to PropertySchema.str(
                    "Constraint type.",
                    enumValues = listOf(
                        "track_to", "copy_location", "copy_rotation", "copy_scale",
                        "follow_path", "limit_transform", "look_at",
                    ),
                ),
                "targetId" to PropertySchema.id("Target object ID (required except limit_transform)."),
                "influence" to PropertySchema.num("Constraint influence weight (0..1).", 0.0, 1.0),
                "axes" to PropertySchema.boolVec(3, "Boolean [x, y, z] axis mask."),
                "min" to PropertySchema.vec(3, "Minimum transform bounds [x, y, z]."),
                "max" to PropertySchema.vec(3, "Maximum transform bounds [x, y, z]."),
            ),
        ),
        // 24. set_timeline
        ToolSchema(
            name = "set_timeline",
            description = "Update timeline frame range, FPS, playhead frame, or looping mode.",
            kind = ToolKind.MUTATING,
            properties = linkedMapOf(
                "startFrame" to PropertySchema.int("Start frame (0..99999).", minimum = 0, maximum = 99999),
                "endFrame" to PropertySchema.int("End frame (1..100000).", minimum = 1, maximum = 100000),
                "fps" to PropertySchema.num("Frames per second (1..120).", 1.0, 120.0),
                "currentFrame" to PropertySchema.num("Playhead frame (0..100000).", 0.0, 100000.0),
                "loop" to PropertySchema.bool("Loop playback when reaching endFrame."),
            ),
        ),
        // 25. set_keyframe
        ToolSchema(
            name = "set_keyframe",
            description = "Insert or overwrite an animation keyframe with interpolation and easing.",
            kind = ToolKind.MUTATING,
            required = listOf("targetId", "property", "frame", "value"),
            properties = linkedMapOf(
                "targetId" to PropertySchema.id("Animated object/light/camera/material ID."),
                "property" to PropertySchema.str("Animatable property path (1..160).", minLength = 1, maxLength = 160),
                "frame" to PropertySchema.num("Keyframe frame (0..100000).", 0.0, 100000.0),
                "value" to PropertySchema(
                    type = SchemaType.ARRAY,
                    description = "Scalar as [v] (bare number also accepted), vec3 as [x,y,z], baseColor as [r,g,b,a].",
                    minItems = 1,
                    maxItems = 4,
                    items = PropertySchema.num(),
                ),
                "interpolation" to PropertySchema.str(
                    "Curve interpolation mode.",
                    enumValues = listOf("CONSTANT", "LINEAR", "BEZIER", "QUAD", "CUBIC", "BACK", "BOUNCE", "ELASTIC"),
                ),
                "easing" to PropertySchema.str(
                    "Easing direction.",
                    enumValues = listOf("AUTO", "EASE_IN", "EASE_OUT", "EASE_IN_OUT"),
                ),
                "handleLeft" to PropertySchema.vec(2, "Left Bezier handle offset [dx, dy]."),
                "handleRight" to PropertySchema.vec(2, "Right Bezier handle offset [dx, dy]."),
            ),
        ),
        // 26. delete_keyframes
        ToolSchema(
            name = "delete_keyframes",
            description = "Delete keyframes for a target, optionally filtered by property and frame range.",
            kind = ToolKind.MUTATING,
            required = listOf("targetId"),
            properties = linkedMapOf(
                "targetId" to PropertySchema.id("Target object ID."),
                "property" to PropertySchema.str("Optional property path filter (1..160).", minLength = 1, maxLength = 160),
                "frameStart" to PropertySchema.num("Inclusive range start frame (0..100000).", 0.0, 100000.0),
                "frameEnd" to PropertySchema.num("Inclusive range end frame (0..100000).", 0.0, 100000.0),
            ),
        ),
        // 27. configure_physics
        ToolSchema(
            name = "configure_physics",
            description = "Attach or update rigid body, particle, cloth, or force field physics on an object.",
            kind = ToolKind.MUTATING,
            required = listOf("objectId", "kind"),
            properties = linkedMapOf(
                "objectId" to PropertySchema.id("Target object ID."),
                "kind" to PropertySchema.str("Physics simulation kind.", enumValues = PolymorphicParamSchemas.physicsKinds),
                "config" to PolymorphicParamSchemas.physicsConfigSchema,
            ),
        ),
        // 28. bake_physics
        ToolSchema(
            name = "bake_physics",
            description = "Deterministically bake physics simulations into frame cache.",
            kind = ToolKind.MUTATING,
            properties = linkedMapOf(
                "startFrame" to PropertySchema.int("Bake start frame (0..99999).", minimum = 0, maximum = 99999),
                "endFrame" to PropertySchema.int("Bake end frame (1..100000).", minimum = 1, maximum = 100000),
            ),
        ),
        // 29. load_template
        ToolSchema(
            name = "load_template",
            description = "Load one of the 8 premade parametric animation templates.",
            kind = ToolKind.MUTATING,
            required = listOf("templateId"),
            properties = linkedMapOf(
                "templateId" to PropertySchema.str(
                    "Premade template identifier.",
                    enumValues = listOf(
                        "bouncing_ball", "product_turntable", "solar_system", "logo_reveal",
                        "neon_flythrough", "pendulum_physics", "walk_cycle", "particle_fountain",
                    ),
                ),
                "mode" to PropertySchema.str("Scene merge mode.", enumValues = listOf("replace", "merge")),
                "overrides" to PolymorphicParamSchemas.templateOverridesSchema,
            ),
        ),
        // 30. render_scene
        ToolSchema(
            name = "render_scene",
            description = "Render a frame, sequence, GIF, or MP4 video using realtime or CPU path tracer.",
            kind = ToolKind.NON_MUTATING_RENDER,
            required = listOf("outputType"),
            properties = linkedMapOf(
                "outputType" to PropertySchema.str(
                    "Render output format.",
                    enumValues = listOf("image_png", "image_jpg", "png_sequence", "video_mp4", "gif"),
                ),
                "renderer" to PropertySchema.str("Render backend.", enumValues = listOf("realtime", "path_trace")),
                "width" to PropertySchema.int("Output width in pixels (128..3840).", minimum = 128, maximum = 3840),
                "height" to PropertySchema.int("Output height in pixels (128..2160).", minimum = 128, maximum = 2160),
                "samples" to PropertySchema.int("Path trace samples per pixel (1..1024).", minimum = 1, maximum = 1024),
                "maxBounces" to PropertySchema.int("Path trace max ray bounces (1..12).", minimum = 1, maximum = 12),
                "frame" to PropertySchema.num("Single frame to render (0..100000).", 0.0, 100000.0),
                "startFrame" to PropertySchema.int("Sequence start frame (0..99999).", minimum = 0, maximum = 99999),
                "endFrame" to PropertySchema.int("Sequence end frame (1..100000).", minimum = 1, maximum = 100000),
                "transparentBg" to PropertySchema.bool("Render transparent alpha background."),
                "toneMap" to PropertySchema.str("Tone mapping operator.", enumValues = listOf("ACES", "FILMIC", "LINEAR")),
                "denoise" to PropertySchema.bool("Apply À-Trous denoiser after path tracing."),
            ),
        ),
        // 31. save_or_export
        ToolSchema(
            name = "save_or_export",
            description = "Save project (.apro) or export 3D asset (glb, gltf, obj, stl) to a safe filename.",
            kind = ToolKind.NON_MUTATING_IO,
            required = listOf("format"),
            properties = linkedMapOf(
                "format" to PropertySchema.str("Export format.", enumValues = listOf("apro", "glb", "gltf", "obj", "stl")),
                "filename" to PropertySchema.str("Safe base filename (1..128, no path traversal).", minLength = 1, maxLength = 128),
                "convertYUpToZUp" to PropertySchema.bool("Convert canonical +Y-up to Blender +Z-up on export."),
            ),
        ),
        // 32. undo_last
        ToolSchema(
            name = "undo_last",
            description = "Revert recent mutating commands by step count or atomically by batchId.",
            kind = ToolKind.HISTORY_CONTROL,
            properties = linkedMapOf(
                "steps" to PropertySchema.int("Number of history steps to undo (1..50).", minimum = 1, maximum = 50),
                "batchId" to PropertySchema.id("Rollback entire AI turn sharing this batchId."),
            ),
        ),
    )

    val byName: Map<String, ToolSchema> = all.associateBy { it.name }

    operator fun get(name: String): ToolSchema? = byName[name]

    fun exportTools(dialect: SchemaDialect): JsonArray =
        JsonArray(all.map { it.toToolDefinitionJson(dialect) })
}
