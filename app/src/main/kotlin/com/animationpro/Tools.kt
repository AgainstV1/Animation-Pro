package com.animationpro

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** MCP tool definitions and dispatch — the whole agent-facing surface of the app. */
object Tools {

    private const val PRIMITIVES = "cube, sphere, plane, cylinder, cone, torus"

    private fun vec3(desc: String): JSONObject = JSONObject()
        .put("type", "array")
        .put("items", JSONObject().put("type", "number"))
        .put("minItems", 3)
        .put("maxItems", 3)
        .put("description", desc)

    private fun tool(name: String, description: String, props: JSONObject, required: List<String>): JSONObject =
        JSONObject()
            .put("name", name)
            .put("description", description)
            .put("inputSchema", JSONObject()
                .put("type", "object")
                .put("properties", props)
                .put("required", JSONArray(required))
                .put("additionalProperties", false))

    fun definitions(): JSONArray {
        val list = JSONArray()

        list.put(tool(
            "scene_new",
            "Start a fresh empty scene. Optional: name, fps, frame_start, frame_end, width, height.",
            JSONObject()
                .put("name", JSONObject().put("type", "string"))
                .put("fps", JSONObject().put("type", "integer"))
                .put("frame_start", JSONObject().put("type", "integer"))
                .put("frame_end", JSONObject().put("type", "integer"))
                .put("width", JSONObject().put("type", "integer"))
                .put("height", JSONObject().put("type", "integer")),
            emptyList(),
        ))

        list.put(tool(
            "scene_inspect",
            "Return the whole scene document (camera, objects, lights, keyframes).",
            JSONObject(), emptyList(),
        ))

        list.put(tool(
            "scene_load",
            "Replace the whole scene with the given scene object (same shape as scene_inspect returns).",
            JSONObject().put("scene", JSONObject().put("type", "object")),
            listOf("scene"),
        ))

        list.put(tool(
            "scene_export",
            "Write the scene JSON to a file and return its path.",
            JSONObject().put("path", JSONObject().put("type", "string")),
            emptyList(),
        ))

        list.put(tool(
            "scene_create_primitive",
            "Add a mesh primitive to the scene: $PRIMITIVES.",
            JSONObject()
                .put("type", JSONObject().put("type", "string")
                    .put("enum", JSONArray(listOf("cube", "sphere", "plane", "cylinder", "cone", "torus"))))
                .put("name", JSONObject().put("type", "string"))
                .put("location", vec3("Position [x,y,z] in metres"))
                .put("rotation_deg", vec3("Rotation [x,y,z] in degrees"))
                .put("scale", vec3("Scale [x,y,z]"))
                .put("size", JSONObject().put("type", "number").put("minimum", 0.001))
                .put("color", vec3("RGB 0..1")),
            listOf("type"),
        ))

        list.put(tool(
            "object_transform",
            "Set (or with relative=true add/multiply) the transform of an object.",
            JSONObject()
                .put("name", JSONObject().put("type", "string"))
                .put("location", vec3("Position [x,y,z]"))
                .put("rotation_deg", vec3("Rotation [x,y,z] in degrees"))
                .put("scale", vec3("Scale [x,y,z]"))
                .put("relative", JSONObject().put("type", "boolean")),
            listOf("name"),
        ))

        list.put(tool(
            "object_delete",
            "Delete an object by name.",
            JSONObject().put("name", JSONObject().put("type", "string")),
            listOf("name"),
        ))

        list.put(tool(
            "object_duplicate",
            "Duplicate an object under a new name.",
            JSONObject()
                .put("name", JSONObject().put("type", "string"))
                .put("new_name", JSONObject().put("type", "string")),
            listOf("name", "new_name"),
        ))

        list.put(tool(
            "material_set",
            "Set an object's colour, roughness, metallic and emissive values.",
            JSONObject()
                .put("name", JSONObject().put("type", "string"))
                .put("color", vec3("RGB 0..1"))
                .put("roughness", JSONObject().put("type", "number").put("minimum", 0.0).put("maximum", 1.0))
                .put("metallic", JSONObject().put("type", "number").put("minimum", 0.0).put("maximum", 1.0))
                .put("emissive", vec3("RGB 0..1 added after lighting")),
            listOf("name"),
        ))

        list.put(tool(
            "light_create",
            "Add a light: type 'sun' (direction) or 'point' (position).",
            JSONObject()
                .put("type", JSONObject().put("type", "string").put("enum", JSONArray(listOf("sun", "point"))))
                .put("name", JSONObject().put("type", "string"))
                .put("position", vec3("For point lights"))
                .put("direction", vec3("For sun lights"))
                .put("color", vec3("RGB 0..1"))
                .put("intensity", JSONObject().put("type", "number")),
            listOf("type"),
        ))

        list.put(tool(
            "camera_set",
            "Set camera position, look-at target and field of view (degrees).",
            JSONObject()
                .put("position", vec3("Camera position"))
                .put("target", vec3("Look-at point"))
                .put("fov", JSONObject().put("type", "number").put("minimum", 5.0).put("maximum", 120.0)),
            emptyList(),
        ))

        list.put(tool(
            "timeline_configure",
            "Set fps, frame range and default output resolution.",
            JSONObject()
                .put("fps", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 120))
                .put("frame_start", JSONObject().put("type", "integer"))
                .put("frame_end", JSONObject().put("type", "integer"))
                .put("width", JSONObject().put("type", "integer").put("minimum", 16).put("maximum", 3840))
                .put("height", JSONObject().put("type", "integer").put("minimum", 16).put("maximum", 2160)),
            emptyList(),
        ))

        list.put(tool(
            "keyframe_insert",
            "Key a property (location, rotation_deg or scale) of an object at a frame. Values interpolate linearly.",
            JSONObject()
                .put("object", JSONObject().put("type", "string"))
                .put("property", JSONObject().put("type", "string")
                    .put("enum", JSONArray(listOf("location", "rotation_deg", "scale"))))
                .put("frame", JSONObject().put("type", "integer"))
                .put("value", vec3("Value [x,y,z]")),
            listOf("object", "property", "frame", "value"),
        ))

        list.put(tool(
            "keyframe_delete",
            "Remove a keyframe.",
            JSONObject()
                .put("object", JSONObject().put("type", "string"))
                .put("property", JSONObject().put("type", "string"))
                .put("frame", JSONObject().put("type", "integer")),
            listOf("object", "property", "frame"),
        ))

        list.put(tool(
            "render_still",
            "Render one frame to a PNG file and return its path.",
            JSONObject()
                .put("frame", JSONObject().put("type", "integer"))
                .put("path", JSONObject().put("type", "string"))
                .put("width", JSONObject().put("type", "integer"))
                .put("height", JSONObject().put("type", "integer")),
            emptyList(),
        ))

        list.put(tool(
            "render_animation_mp4",
            "Render a frame range to an H.264 MP4 file and return its path.",
            JSONObject()
                .put("path", JSONObject().put("type", "string"))
                .put("fps", JSONObject().put("type", "integer"))
                .put("frame_start", JSONObject().put("type", "integer"))
                .put("frame_end", JSONObject().put("type", "integer"))
                .put("width", JSONObject().put("type", "integer"))
                .put("height", JSONObject().put("type", "integer")),
            emptyList(),
        ))

        list.put(tool(
            "render_preview",
            "Render a small preview still from the camera and return it as an IMAGE so you can look at it " +
                "before the final render (default 320x180). Cheap: use it to check framing, floating objects, proportions.",
            JSONObject()
                .put("frame", JSONObject().put("type", "integer"))
                .put("width", JSONObject().put("type", "integer").put("minimum", 16).put("maximum", 1920))
                .put("height", JSONObject().put("type", "integer").put("minimum", 16).put("maximum", 1080)),
            emptyList(),
        ))

        list.put(tool(
            "render_start",
            "Start an MP4 render in the background and return a job id immediately (use render_status to poll). " +
                "Use this for anything longer than a couple of seconds so the request does not time out.",
            JSONObject()
                .put("path", JSONObject().put("type", "string"))
                .put("fps", JSONObject().put("type", "integer"))
                .put("frame_start", JSONObject().put("type", "integer"))
                .put("frame_end", JSONObject().put("type", "integer"))
                .put("width", JSONObject().put("type", "integer"))
                .put("height", JSONObject().put("type", "integer")),
            emptyList(),
        ))

        list.put(tool(
            "render_status",
            "Check a background render job: state (running / done / error), progress 0..1 and the file path when done.",
            JSONObject().put("job", JSONObject().put("type", "string")),
            listOf("job"),
        ))

        return list
    }

    // ------------------------------------------------------------------ call

    private fun ok(payload: JSONObject): JSONObject = result(payload.toString(), false)
    private fun fail(message: String): JSONObject = result(message, true)

    private fun result(text: String, isError: Boolean): JSONObject = JSONObject()
        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
        .put("isError", isError)

    private fun optVec(args: JSONObject, key: String): FloatArray? {
        val a = args.optJSONArray(key) ?: return null
        if (a.length() < 3) throw SceneException("$key must be [x, y, z]")
        return floatArrayOf(a.optDouble(0).toFloat(), a.optDouble(1).toFloat(), a.optDouble(2).toFloat())
    }

    fun call(scene: Scene, name: String, args: JSONObject, outDir: File): JSONObject {
        try {
            return when (name) {
                "scene_new" -> {
                    scene.reset(args.optString("name", "scene"))
                    scene.configureTimeline(
                        if (args.has("fps")) args.optInt("fps") else null,
                        if (args.has("frame_start")) args.optInt("frame_start") else null,
                        if (args.has("frame_end")) args.optInt("frame_end") else null,
                        if (args.has("width")) args.optInt("width") else null,
                        if (args.has("height")) args.optInt("height") else null,
                    )
                    ok(scene.summary())
                }

                "scene_inspect" -> ok(scene.json)

                "scene_load" -> {
                    val src = args.optJSONObject("scene") ?: throw SceneException("'scene' must be an object")
                    scene.replaceWith(src)
                    ok(scene.summary())
                }

                "scene_export" -> {
                    val file = fileFor(outDir, args.optString("path", ""), "scene.json")
                    file.writeText(scene.json.toString(2))
                    ok(JSONObject().put("file", file.absolutePath))
                }

                "scene_create_primitive" -> {
                    val type = args.optString("type", "cube")
                    val allowed = listOf("cube", "sphere", "plane", "cylinder", "cone", "torus")
                    if (type !in allowed) throw SceneException("Unknown primitive: $type (use ${allowed.joinToString()})")
                    val defaultName = type.replaceFirstChar { it.uppercase() } + "_" + (scene.objects().length() + 1)
                    val name = args.optString("name", defaultName).ifBlank { defaultName }
                    val obj = scene.addPrimitive(
                        type = type,
                        name = name,
                        location = optVec(args, "location") ?: floatArrayOf(0f, 0f, 0f),
                        rotationDeg = optVec(args, "rotation_deg") ?: floatArrayOf(0f, 0f, 0f),
                        scale = optVec(args, "scale") ?: floatArrayOf(1f, 1f, 1f),
                        size = args.optDouble("size", 1.0).toFloat(),
                        color = optVec(args, "color") ?: floatArrayOf(0.8f, 0.8f, 0.8f),
                    )
                    ok(obj)
                }

                "object_transform" -> {
                    val name = args.optString("name")
                    if (name.isEmpty()) throw SceneException("name is required")
                    scene.transform(
                        name,
                        optVec(args, "location"),
                        optVec(args, "rotation_deg"),
                        optVec(args, "scale"),
                        args.optBoolean("relative", false),
                    )
                    ok(scene.findObject(name)!!)
                }

                "object_delete" -> {
                    val name = args.optString("name")
                    scene.deleteObject(name)
                    ok(JSONObject().put("deleted", name))
                }

                "object_duplicate" -> {
                    val name = args.optString("name")
                    val newName = args.optString("new_name")
                    if (newName.isEmpty()) throw SceneException("new_name is required")
                    scene.duplicateObject(name, newName)
                    ok(JSONObject().put("name", newName))
                }

                "material_set" -> {
                    val name = args.optString("name")
                    scene.setMaterial(
                        name,
                        optVec(args, "color"),
                        if (args.has("roughness")) args.optDouble("roughness") else null,
                        if (args.has("metallic")) args.optDouble("metallic") else null,
                        optVec(args, "emissive"),
                    )
                    ok(scene.findObject(name)!!)
                }

                "light_create" -> {
                    val type = args.optString("type", "sun")
                    if (type != "sun" && type != "point") throw SceneException("type must be 'sun' or 'point'")
                    val light = scene.addLight(
                        type = type,
                        name = args.optString("name", "Light_${scene.lights().length() + 1}"),
                        position = optVec(args, "position"),
                        direction = optVec(args, "direction"),
                        color = optVec(args, "color") ?: floatArrayOf(1f, 1f, 1f),
                        intensity = args.optDouble("intensity", 1.0),
                    )
                    ok(light)
                }

                "camera_set" -> {
                    scene.setCamera(
                        optVec(args, "position"),
                        optVec(args, "target"),
                        if (args.has("fov")) args.optDouble("fov") else null,
                    )
                    ok(scene.json.getJSONObject("camera"))
                }

                "timeline_configure" -> {
                    scene.configureTimeline(
                        if (args.has("fps")) args.optInt("fps") else null,
                        if (args.has("frame_start")) args.optInt("frame_start") else null,
                        if (args.has("frame_end")) args.optInt("frame_end") else null,
                        if (args.has("width")) args.optInt("width") else null,
                        if (args.has("height")) args.optInt("height") else null,
                    )
                    ok(scene.summary())
                }

                "keyframe_insert" -> {
                    val obj = args.optString("object")
                    val prop = args.optString("property", "location")
                    if (prop !in listOf("location", "rotation_deg", "scale")) throw SceneException("property must be location, rotation_deg or scale")
                    val frame = args.optInt("frame", 1)
                    val value = optVec(args, "value") ?: throw SceneException("value must be [x, y, z]")
                    scene.keyframeInsert(obj, prop, frame, value)
                    ok(JSONObject().put("object", obj).put("property", prop).put("frame", frame).put("value", arr(value)))
                }

                "keyframe_delete" -> {
                    val obj = args.optString("object")
                    val prop = args.optString("property", "location")
                    val frame = args.optInt("frame", 1)
                    scene.keyframeDelete(obj, prop, frame)
                    ok(JSONObject().put("deleted", "$obj.$prop@$frame"))
                }

                "render_still" -> {
                    val frame = args.optInt("frame", scene.json.optInt("frame_start", 1))
                    val w = args.optInt("width", scene.json.optInt("width", 640)).coerceIn(16, 3840)
                    val h = args.optInt("height", scene.json.optInt("height", 360)).coerceIn(16, 2160)
                    val pixels = Renderer.renderFrame(scene, frame, w, h)
                    val file = fileFor(outDir, args.optString("path", ""), "still_$frame.png")
                    Output.savePng(pixels, w, h, file)
                    val result = JSONObject().put("file", file.absolutePath).put("frame", frame).put("width", w).put("height", h)
                    Output.publish(file, false)?.let { result.put("gallery", it) }
                    ok(result)
                }

                "render_animation_mp4" -> {
                    val fps = args.optInt("fps", scene.json.optInt("fps", 24)).coerceIn(1, 120)
                    val start = args.optInt("frame_start", scene.json.optInt("frame_start", 1))
                    val end = args.optInt("frame_end", scene.json.optInt("frame_end", 48))
                    if (end < start) throw SceneException("frame_end must be >= frame_start")
                    val count = end - start + 1
                    val w = args.optInt("width", scene.json.optInt("width", 640)).coerceIn(16, 3840)
                    val h = args.optInt("height", scene.json.optInt("height", 360)).coerceIn(16, 2160)
                    val file = fileFor(outDir, args.optString("path", ""), "animation.mp4")
                    Output.encodeMp4(w, h, fps, count, file) { i -> Renderer.renderFrame(scene, start + i, w, h) }
                    val result = JSONObject()
                        .put("file", file.absolutePath)
                        .put("frames", count)
                        .put("fps", fps)
                        .put("width", w)
                        .put("height", h)
                        .put("duration_sec", count.toDouble() / fps)
                    Output.publish(file, true)?.let { result.put("gallery", it) }
                    ok(result)
                }

                "render_preview" -> {
                    val frame = args.optInt("frame", scene.json.optInt("frame_start", 1))
                    val w = args.optInt("width", 320).coerceIn(16, 1920)
                    val h = args.optInt("height", (w * 9 / 16).coerceAtLeast(16)).coerceIn(16, 1080)
                    val pixels = Renderer.renderFrame(scene, frame, w, h)
                    val png = Output.pngBytes(pixels, w, h)
                    JSONObject()
                        .put("content", JSONArray()
                            .put(JSONObject().put("type", "image")
                                .put("data", Base64.getEncoder().encodeToString(png))
                                .put("mimeType", "image/png"))
                            .put(JSONObject().put("type", "text")
                                .put("text", "preview frame $frame ${w}x${h}")))
                        .put("isError", false)
                }

                "render_start" -> ok(RenderJobs.start(scene, args, outDir))

                "render_status" -> ok(RenderJobs.status(args.optString("job")))


                else -> fail("Unknown tool: $name")
            }
        } catch (e: SceneException) {
            return fail(e.message ?: "error")
        } catch (e: Exception) {
            return fail("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun fileFor(outDir: File, requested: String, fallback: String): File {
        val name = requested.ifBlank { fallback }
        val f = File(name)
        return if (f.isAbsolute) f else File(outDir, name)
    }
}


/** Background MP4 render jobs (render_start / render_status) so long renders never time out. */
object RenderJobs {
    private val jobs = ConcurrentHashMap<String, JSONObject>()
    private val seq = AtomicInteger(1)

    fun start(scene: Scene, args: JSONObject, outDir: File): JSONObject {
        val id = "job-" + seq.getAndIncrement()
        val job = JSONObject().put("job", id).put("state", "running").put("progress", 0.0)
        jobs[id] = job

        // snapshot so later scene edits do not change a render in flight
        val snap = Scene()
        snap.replaceWith(JSONObject(scene.json.toString()))

        val fps = args.optInt("fps", snap.json.optInt("fps", 24)).coerceIn(1, 120)
        val start = args.optInt("frame_start", snap.json.optInt("frame_start", 1))
        val end = args.optInt("frame_end", snap.json.optInt("frame_end", 48))
        val w = args.optInt("width", snap.json.optInt("width", 640)).coerceIn(16, 3840)
        val h = args.optInt("height", snap.json.optInt("height", 360)).coerceIn(16, 2160)
        val count = (end - start + 1).coerceAtLeast(1)
        val name = args.optString("path", "").ifBlank { "animation.mp4" }
        val file = File(name).let { if (it.isAbsolute) it else File(outDir, name) }

        Thread({
            try {
                Output.encodeMp4(w, h, fps, count, file) { i ->
                    val px = Renderer.renderFrame(snap, start + i, w, h)
                    job.put("progress", (i + 1).toDouble() / count)
                    px
                }
                job.put("state", "done").put("progress", 1.0)
                    .put("file", file.absolutePath)
                    .put("frames", count).put("fps", fps)
                    .put("width", w).put("height", h)
                Output.publish(file, true)?.let { job.put("gallery", it) }
            } catch (e: Exception) {
                job.put("state", "error").put("error", e.message ?: e.javaClass.simpleName)
            }
        }, "render-$id").start()
        return job
    }

    fun status(id: String): JSONObject {
        if (id.isEmpty()) throw SceneException("job is required")
        return jobs[id] ?: throw SceneException("Unknown job: $id")
    }
}
