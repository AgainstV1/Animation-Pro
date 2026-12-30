package com.animationpro.core.protocol

/**
 * Flat union JSON Schemas + discriminator-specific allowlists for polymorphic
 * tool object parameters (`add_modifier.params`, `update_modifier.params`,
 * `configure_physics.config`, `load_template.overrides`).
 *
 * This avoids `$ref`, `oneOf`, `anyOf`, and `if/then` so every LLM provider
 * accepts the wire schema verbatim while [CommandValidator] still strictly
 * rejects cross-variant keys.
 */
object PolymorphicParamSchemas {

    val modifierTypes: List<String> = listOf(
        "subsurf",
        "mirror",
        "array",
        "bevel",
        "solidify",
        "boolean",
        "displace",
        "wave",
        "smooth",
        "decimate",
        "wireframe",
    )

    val physicsKinds: List<String> = listOf(
        "rigid_body",
        "particles",
        "cloth",
        "force_field",
    )

    val modifierParamsSchema: PropertySchema = PropertySchema.obj(
        description = "Modifier-specific parameters matching the chosen modifier type.",
        properties = linkedMapOf(
            // subsurf
            "levels" to PropertySchema.int("Subsurf viewport levels (0..3).", minimum = 0, maximum = 3),
            "renderLevels" to PropertySchema.int("Subsurf render levels (0..4).", minimum = 0, maximum = 4),
            // mirror / wave
            "axes" to PropertySchema.boolVec(3, "Boolean [x, y, z] axis mask."),
            "useBisect" to PropertySchema.bool("Bisect mesh along mirror plane."),
            "mergeThreshold" to PropertySchema.num("Mirror vertex merge distance (0..1).", 0.0, 1.0),
            "clipping" to PropertySchema.bool("Prevent vertices crossing mirror plane."),
            // array
            "count" to PropertySchema.int("Array duplicate count (1..500).", minimum = 1, maximum = 500),
            "relativeOffset" to PropertySchema.vec(3, "Array relative offset [x, y, z]."),
            "constantOffset" to PropertySchema.vec(3, "Array constant offset [x, y, z]."),
            "offsetObjectId" to PropertySchema.id("Array object offset ID."),
            // bevel
            "width" to PropertySchema.num("Bevel width (0..10).", 0.0, 10.0),
            "segments" to PropertySchema.int("Bevel segment count (1..8).", minimum = 1, maximum = 8),
            "angleLimitDeg" to PropertySchema.num("Bevel angle limit in degrees (0..180).", 0.0, 180.0),
            // solidify / wireframe
            "thickness" to PropertySchema.num("Thickness (-10..10 for solidify; 0.001..10 for wireframe).", -10.0, 10.0),
            "offset" to PropertySchema.num("Solidify offset (-1..1).", -1.0, 1.0),
            "evenThickness" to PropertySchema.bool("Maintain even solidify thickness."),
            // boolean
            "operation" to PropertySchema.str("Boolean op.", enumValues = listOf("union", "difference", "intersect")),
            "targetObjectId" to PropertySchema.id("Boolean operand object ID."),
            "solver" to PropertySchema.str("Boolean solver.", enumValues = listOf("exact", "voxel")),
            // displace
            "strength" to PropertySchema.num("Displace strength (-100..100).", -100.0, 100.0),
            "midlevel" to PropertySchema.num("Displace midlevel (0..1).", 0.0, 1.0),
            "textureType" to PropertySchema.str("Displace texture.", enumValues = listOf("noise", "voronoi", "wave")),
            "scale" to PropertySchema.num("Displace texture scale (0.01..100).", 0.01, 100.0),
            // wave
            "amplitude" to PropertySchema.num("Wave amplitude (-100..100).", -100.0, 100.0),
            "frequency" to PropertySchema.num("Wave frequency (0.01..100).", 0.01, 100.0),
            "phase" to PropertySchema.num("Wave phase (-1000..1000).", -1000.0, 1000.0),
            "speed" to PropertySchema.num("Wave speed (-100..100).", -100.0, 100.0),
            // smooth
            "iterations" to PropertySchema.int("Smooth iterations (1..50).", minimum = 1, maximum = 50),
            "factor" to PropertySchema.num("Smooth factor (0..1).", 0.0, 1.0),
            // decimate
            "ratio" to PropertySchema.num("Decimate ratio (0.01..1.0).", 0.01, 1.0),
            // wireframe
            "replaceOriginal" to PropertySchema.bool("Replace original mesh with wireframe."),
        ),
    )

    val physicsConfigSchema: PropertySchema = PropertySchema.obj(
        description = "Physics configuration matching the chosen physics kind.",
        properties = linkedMapOf(
            // rigid_body
            "mode" to PropertySchema.str("Rigid body mode.", enumValues = listOf("static", "dynamic", "kinematic")),
            "shape" to PropertySchema.str("Collider shape.", enumValues = listOf("box", "sphere", "capsule", "mesh_bounds")),
            "mass" to PropertySchema.num("Mass in kg (0.001..10000).", 0.001, 10000.0),
            "restitution" to PropertySchema.num("Restitution/bounce (0..1).", 0.0, 1.0),
            "friction" to PropertySchema.num("Friction (0..2).", 0.0, 2.0),
            "linearDamping" to PropertySchema.num("Linear damping (0..1).", 0.0, 1.0),
            "angularDamping" to PropertySchema.num("Angular damping (0..1).", 0.0, 1.0),
            "gravity" to PropertySchema.vec(3, "Gravity vector [x, y, z]."),
            "initialVelocity" to PropertySchema.vec(3, "Initial velocity [x, y, z]."),
            // particles
            "emitterShape" to PropertySchema.str("Emitter shape.", enumValues = listOf("point", "plane", "sphere", "mesh_surface")),
            "emitRate" to PropertySchema.num("Particles per second (0..10000).", 0.0, 10000.0),
            "maxParticles" to PropertySchema.int("Maximum active particles (1..10000).", minimum = 1, maximum = 10000),
            "speed" to PropertySchema.num("Particle speed (0..200).", 0.0, 200.0),
            "spreadDeg" to PropertySchema.num("Cone spread angle in degrees (0..180).", 0.0, 180.0),
            "lifetimeSec" to PropertySchema.num("Particle lifetime in seconds (0.05..60).", 0.05, 60.0),
            "drag" to PropertySchema.num("Aerodynamic drag (0..1).", 0.0, 1.0),
            "seed" to PropertySchema.int("Deterministic RNG seed.", minimum = 0, maximum = Int.MAX_VALUE),
            "sizeStart" to PropertySchema.num("Starting size (0.001..10).", 0.001, 10.0),
            "sizeEnd" to PropertySchema.num("Ending size (0..10).", 0.0, 10.0),
            "colorStart" to PropertySchema.vec(4, "Starting RGBA color (0..1).", 0.0, 1.0),
            "colorEnd" to PropertySchema.vec(4, "Ending RGBA color (0..1).", 0.0, 1.0),
            // cloth
            "pinnedIndices" to PropertySchema.intArray(0, 4000, itemMin = 0, description = "Pinned cloth vertex indices."),
            "stiffness" to PropertySchema.num("Cloth stiffness (0..1).", 0.0, 1.0),
            "damping" to PropertySchema.num("Cloth damping (0..1).", 0.0, 1.0),
            "iterations" to PropertySchema.int("Cloth solver iterations (1..32).", minimum = 1, maximum = 32),
            "wind" to PropertySchema.vec(3, "Wind vector [x, y, z]."),
            // force_field
            "fieldType" to PropertySchema.str(
                "Force field type.",
                enumValues = listOf("wind", "turbulence", "vortex", "radial_gravity"),
            ),
            "strength" to PropertySchema.num("Field strength (-1000..1000).", -1000.0, 1000.0),
            "radius" to PropertySchema.num("Field influence radius (0.01..1000).", 0.01, 1000.0),
            "direction" to PropertySchema.vec(3, "Force direction [x, y, z]."),
            "noiseScale" to PropertySchema.num("Turbulence noise scale (0.01..100).", 0.01, 100.0),
        ),
    )

    val templateOverridesSchema: PropertySchema = PropertySchema.obj(
        description = "Optional parametric overrides for a premade animation template.",
        properties = linkedMapOf(
            "text" to PropertySchema.str("Template display text (1..128).", minLength = 1, maxLength = 128),
            "primaryColor" to PropertySchema.vec(4, "Primary RGBA color (0..1).", 0.0, 1.0),
            "secondaryColor" to PropertySchema.vec(4, "Secondary RGBA color (0..1).", 0.0, 1.0),
            "accentColor" to PropertySchema.vec(4, "Accent RGBA color (0..1).", 0.0, 1.0),
            "durationSec" to PropertySchema.num("Animation duration in seconds (0.5..300).", 0.5, 300.0),
            "fps" to PropertySchema.num("Frames per second (1..120).", 1.0, 120.0),
            "speed" to PropertySchema.num("Playback/motion speed multiplier (0.1..10).", 0.1, 10.0),
            "bounceHeight" to PropertySchema.num("Bounce apex height in meters (0.1..50).", 0.1, 50.0),
            "orbitRadius" to PropertySchema.num("Camera/object orbit radius in meters (0.5..100).", 0.5, 100.0),
            "objectCount" to PropertySchema.int("Element count (1..200).", minimum = 1, maximum = 200),
            "renderer" to PropertySchema.str("Default renderer.", enumValues = listOf("realtime", "path_trace")),
            "width" to PropertySchema.int("Render width (128..3840).", minimum = 128, maximum = 3840),
            "height" to PropertySchema.int("Render height (128..2160).", minimum = 128, maximum = 2160),
            "samples" to PropertySchema.int("Path trace samples (1..1024).", minimum = 1, maximum = 1024),
        ),
    )

    object ModifierParamRules {
        val allowedKeysByType: Map<String, Set<String>> = mapOf(
            "subsurf" to setOf("levels", "renderLevels"),
            "mirror" to setOf("axes", "useBisect", "mergeThreshold", "clipping"),
            "array" to setOf("count", "relativeOffset", "constantOffset", "offsetObjectId"),
            "bevel" to setOf("width", "segments", "angleLimitDeg"),
            "solidify" to setOf("thickness", "offset", "evenThickness"),
            "boolean" to setOf("operation", "targetObjectId", "solver"),
            "displace" to setOf("strength", "midlevel", "textureType", "scale"),
            "wave" to setOf("amplitude", "frequency", "phase", "speed", "axes"),
            "smooth" to setOf("iterations", "factor"),
            "decimate" to setOf("ratio"),
            "wireframe" to setOf("thickness", "replaceOriginal"),
        )
    }

    object PhysicsConfigRules {
        val allowedKeysByKind: Map<String, Set<String>> = mapOf(
            "rigid_body" to setOf(
                "mode", "shape", "mass", "restitution", "friction",
                "linearDamping", "angularDamping", "gravity", "initialVelocity",
            ),
            "particles" to setOf(
                "emitterShape", "emitRate", "maxParticles", "speed", "spreadDeg",
                "lifetimeSec", "gravity", "drag", "seed", "sizeStart", "sizeEnd",
                "colorStart", "colorEnd",
            ),
            "cloth" to setOf(
                "pinnedIndices", "stiffness", "damping", "iterations", "gravity", "wind",
            ),
            "force_field" to setOf(
                "fieldType", "strength", "radius", "direction", "noiseScale",
            ),
        )
    }

    object TemplateOverrideRules {
        val allowedKeys: Set<String> = templateOverridesSchema.properties!!.keys
    }
}
