package com.animationpro.core.ai

/**
 * Premade animation workflow chip displayed in the BYOK AI Agent drawer.
 */
data class PremadeWorkflow(
    val id: String,
    val title: String,
    val subtitle: String,
    val prompt: String,
)

/**
 * Six curated animation workflows matching `blender_addon/animation_pro_mcp/resources_and_prompts.py`.
 */
object PremadeWorkflows {
    val all: List<PremadeWorkflow> = listOf(
        PremadeWorkflow(
            id = "turntable_showcase",
            title = "Turntable Showcase",
            subtitle = "360° hero spin + MP4",
            prompt = "Build a 360-degree turntable showcase for a hero product object over 120 frames at 30 fps " +
                "in Blender 5.3.1 (use BLENDER_EEVEE). Add a Principled BSDF material (do not set use_nodes), " +
                "three-point AREA lights, aim a 50mm camera at the subject, keyframe Z rotation from 0 to 360 deg " +
                "with LINEAR interpolation, inspect with viewport_screenshot, then call render_animation_mp4.",
        ),
        PremadeWorkflow(
            id = "bouncing_ball_squash_stretch",
            title = "Bouncing Ball",
            subtitle = "Gravity arc & squash",
            prompt = "Create a vibrant coral red UV sphere ball above a plane and animate 3 realistic bounces " +
                "with parabolic gravity timing and squash-and-stretch scale keyframes using keyframe_insert " +
                "(Blender 5.3.1 layered Actions). Inspect with viewport_screenshot and render an H.264 MP4.",
        ),
        PremadeWorkflow(
            id = "logo_reveal_3d",
            title = "3D Logo Reveal",
            subtitle = "Rim light + push-in",
            prompt = "Create a dramatic 3D logo reveal for 'Animation Pro' lasting 4 seconds at 30 fps. " +
                "Position beveled hero geometry, metallic BSDF material, rim and key lights, and animate a smooth " +
                "camera push-in from frame 1 to 120. Verify framing with viewport_screenshot, then export MP4.",
        ),
        PremadeWorkflow(
            id = "neon_corridor_flythrough",
            title = "Neon Corridor Flythrough",
            subtitle = "Emissive tunnel glide",
            prompt = "Build a sleek sci-fi neon corridor flythrough using arrayed frame arches, dark metallic " +
                "floor, cyan and magenta emissive Principled BSDF accent strips, and a camera gliding down the " +
                "corridor over 120 frames in BLENDER_EEVEE. Verify with viewport_screenshot and render MP4.",
        ),
        PremadeWorkflow(
            id = "product_hero_lighting",
            title = "Product Hero Lighting",
            subtitle = "3-point studio rig",
            prompt = "Set up studio three-point hero lighting targeting the active hero object with a dramatic " +
                "mood: warm key AREA light, cool fill AREA light, and strong rim light plus a dark World " +
                "background. Capture viewport_screenshot to verify highlights and contrast.",
        ),
        PremadeWorkflow(
            id = "orbiting_solar_system",
            title = "Orbiting Solar System",
            subtitle = "Nested orbital motion",
            prompt = "Create a stylized orbiting solar system with an emissive sun sphere, 4 distinct planets " +
                "with unique Principled BSDF materials, orbital ring guides, and smooth 360-degree animated " +
                "orbits over 150 frames at 30 fps in BLENDER_EEVEE. Inspect with viewport_screenshot and export MP4.",
        ),
    )

    fun byId(id: String): PremadeWorkflow? = all.firstOrNull { it.id == id }
}
