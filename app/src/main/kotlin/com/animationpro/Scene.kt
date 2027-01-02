package com.animationpro

import org.json.JSONArray
import org.json.JSONObject

class SceneException(message: String) : Exception(message)

fun arr(v: FloatArray): JSONArray {
    val a = JSONArray()
    for (x in v) a.put(x.toDouble())
    return a
}

fun arr(vararg v: Double): JSONArray {
    val a = JSONArray()
    for (x in v) a.put(x)
    return a
}

fun JSONObject.vec(key: String, default: FloatArray): FloatArray {
    val a = optJSONArray(key) ?: return default
    if (a.length() < 3) return default
    return floatArrayOf(a.optDouble(0).toFloat(), a.optDouble(1).toFloat(), a.optDouble(2).toFloat())
}

/** The scene document — the single source of truth every tool and the renderer read. */
class Scene {

    val json: JSONObject = JSONObject()

    init {
        reset()
    }

    fun reset(name: String = "scene") {
        json.put("name", name)
        json.put("fps", 24)
        json.put("frame_start", 1)
        json.put("frame_end", 48)
        json.put("width", 640)
        json.put("height", 360)
        json.put("camera", JSONObject()
            .put("position", arr(4.0, 3.0, 6.0))
            .put("target", arr(0.0, 0.0, 0.0))
            .put("fov", 50.0))
        json.put("objects", JSONArray())
        json.put("lights", JSONArray().put(JSONObject()
            .put("type", "sun")
            .put("direction", arr(-0.5, -1.0, -0.3))
            .put("color", arr(1.0, 1.0, 1.0))
            .put("intensity", 1.0)))
        json.put("keyframes", JSONArray())
    }

    fun objects(): JSONArray = json.getJSONArray("objects")
    fun lights(): JSONArray = json.getJSONArray("lights")
    fun keyframes(): JSONArray = json.getJSONArray("keyframes")

    fun findObject(name: String): JSONObject? {
        val objs = objects()
        for (i in 0 until objs.length()) {
            val o = objs.getJSONObject(i)
            if (o.optString("name") == name) return o
        }
        return null
    }

    private fun requireObject(name: String): JSONObject =
        findObject(name) ?: throw SceneException("Object not found: $name")

    fun addPrimitive(
        type: String,
        name: String,
        location: FloatArray,
        rotationDeg: FloatArray,
        scale: FloatArray,
        size: Float,
        color: FloatArray,
    ): JSONObject {
        if (findObject(name) != null) throw SceneException("An object named $name already exists")
        val o = JSONObject()
            .put("name", name)
            .put("type", type)
            .put("size", size.toDouble())
            .put("location", arr(location))
            .put("rotation_deg", arr(rotationDeg))
            .put("scale", arr(scale))
            .put("color", arr(color))
            .put("roughness", 0.5)
            .put("metallic", 0.0)
        objects().put(o)
        return o
    }

    fun transform(name: String, location: FloatArray?, rotationDeg: FloatArray?, scale: FloatArray?, relative: Boolean) {
        val o = requireObject(name)
        if (location != null) o.put("location", arr(if (relative) add(o.vec("location", floatArrayOf(0f, 0f, 0f)), location) else location))
        if (rotationDeg != null) o.put("rotation_deg", arr(if (relative) add(o.vec("rotation_deg", floatArrayOf(0f, 0f, 0f)), rotationDeg) else rotationDeg))
        if (scale != null) o.put("scale", arr(if (relative) mul(o.vec("scale", floatArrayOf(1f, 1f, 1f)), scale) else scale))
    }

    fun deleteObject(name: String) {
        val objs = objects()
        for (i in 0 until objs.length()) {
            if (objs.getJSONObject(i).optString("name") == name) {
                objs.remove(i)
                return
            }
        }
        throw SceneException("Object not found: $name")
    }

    fun duplicateObject(name: String, newName: String) {
        val src = requireObject(name)
        if (findObject(newName) != null) throw SceneException("An object named $newName already exists")
        val copy = JSONObject(src.toString())
        copy.put("name", newName)
        objects().put(copy)
    }

    fun setMaterial(name: String, color: FloatArray?, roughness: Double?, metallic: Double?, emissive: FloatArray?) {
        val o = requireObject(name)
        if (color != null) o.put("color", arr(color))
        if (roughness != null) o.put("roughness", roughness)
        if (metallic != null) o.put("metallic", metallic)
        if (emissive != null) o.put("emissive", arr(emissive))
    }

    fun addLight(type: String, name: String, position: FloatArray?, direction: FloatArray?, color: FloatArray, intensity: Double): JSONObject {
        val l = JSONObject()
            .put("type", type)
            .put("name", name)
            .put("color", arr(color))
            .put("intensity", intensity)
        if (position != null) l.put("position", arr(position))
        if (direction != null) l.put("direction", arr(direction))
        lights().put(l)
        return l
    }

    fun setCamera(position: FloatArray?, target: FloatArray?, fov: Double?) {
        val cam = json.optJSONObject("camera") ?: JSONObject()
        if (position != null) cam.put("position", arr(position))
        if (target != null) cam.put("target", arr(target))
        if (fov != null) cam.put("fov", fov)
        json.put("camera", cam)
    }

    fun keyframeInsert(objName: String, property: String, frame: Int, value: FloatArray) {
        requireObject(objName)
        val kfs = keyframes()
        for (i in 0 until kfs.length()) {
            val k = kfs.getJSONObject(i)
            if (k.optString("object") == objName && k.optString("property") == property && k.optInt("frame") == frame) {
                k.put("value", arr(value))
                return
            }
        }
        kfs.put(JSONObject()
            .put("object", objName)
            .put("property", property)
            .put("frame", frame)
            .put("value", arr(value)))
    }

    fun keyframeDelete(objName: String, property: String, frame: Int) {
        val kfs = keyframes()
        for (i in 0 until kfs.length()) {
            val k = kfs.getJSONObject(i)
            if (k.optString("object") == objName && k.optString("property") == property && k.optInt("frame") == frame) {
                kfs.remove(i)
                return
            }
        }
        throw SceneException("No keyframe for $objName.$property at frame $frame")
    }

    fun configureTimeline(fps: Int?, frameStart: Int?, frameEnd: Int?, width: Int?, height: Int?) {
        if (fps != null) json.put("fps", fps)
        if (frameStart != null) json.put("frame_start", frameStart)
        if (frameEnd != null) json.put("frame_end", frameEnd)
        if (width != null) json.put("width", width)
        if (height != null) json.put("height", height)
    }

    /** Object transform at a frame: keyframed properties interpolate linearly, the rest is static. */
    fun transformAt(obj: JSONObject, frame: Int): Triple<FloatArray, FloatArray, FloatArray> {
        val name = obj.optString("name")
        val loc = keyframed(name, "location", frame) ?: obj.vec("location", floatArrayOf(0f, 0f, 0f))
        val rot = keyframed(name, "rotation_deg", frame) ?: obj.vec("rotation_deg", floatArrayOf(0f, 0f, 0f))
        val scl = keyframed(name, "scale", frame) ?: obj.vec("scale", floatArrayOf(1f, 1f, 1f))
        return Triple(loc, rot, scl)
    }

    private fun keyframed(objName: String, property: String, frame: Int): FloatArray? {
        val kfs = keyframes()
        var prevF = Int.MIN_VALUE
        var nextF = Int.MAX_VALUE
        var prev: FloatArray? = null
        var next: FloatArray? = null
        for (i in 0 until kfs.length()) {
            val k = kfs.getJSONObject(i)
            if (k.optString("object") != objName || k.optString("property") != property) continue
            val f = k.optInt("frame")
            val v = k.vec("value", floatArrayOf(0f, 0f, 0f))
            if (f <= frame && f >= prevF) {
                prevF = f
                prev = v
            }
            if (f >= frame && f <= nextF) {
                nextF = f
                next = v
            }
        }
        if (prev == null && next == null) return null
        if (prev == null) return next
        if (next == null) return prev
        if (prevF == nextF) return prev
        val a = prev
        val b = next
        val t = (frame - prevF).toFloat() / (nextF - prevF).toFloat()
        return FloatArray(3) { a[it] + (b[it] - a[it]) * t }
    }

    private fun add(a: FloatArray, b: FloatArray) = FloatArray(3) { a[it] + b[it] }
    private fun mul(a: FloatArray, b: FloatArray) = FloatArray(3) { a[it] * b[it] }

    /** Replace the whole document with a loaded scene object (missing keys get defaults). */
    fun replaceWith(src: JSONObject) {
        val keys = ArrayList<String>()
        val it = json.keys()
        while (it.hasNext()) keys.add(it.next())
        for (k in keys) json.remove(k)
        val srcKeys = src.keys()
        while (srcKeys.hasNext()) {
            val k = srcKeys.next()
            json.put(k, src.get(k))
        }
        if (json.optJSONObject("camera") == null) json.put("camera", JSONObject()
            .put("position", arr(4.0, 3.0, 6.0)).put("target", arr(0.0, 0.0, 0.0)).put("fov", 50.0))
        if (json.optJSONArray("objects") == null) json.put("objects", JSONArray())
        if (json.optJSONArray("lights") == null) json.put("lights", JSONArray())
        if (json.optJSONArray("keyframes") == null) json.put("keyframes", JSONArray())
    }

    fun summary(): JSONObject = JSONObject()
        .put("name", json.optString("name"))
        .put("fps", json.optInt("fps"))
        .put("frame_start", json.optInt("frame_start"))
        .put("frame_end", json.optInt("frame_end"))
        .put("width", json.optInt("width"))
        .put("height", json.optInt("height"))
        .put("objects", objects().length())
        .put("lights", lights().length())
        .put("keyframes", keyframes().length())
        .put("object_names", JSONArray().also { a ->
            val objs = objects()
            for (i in 0 until objs.length()) a.put(objs.getJSONObject(i).optString("name"))
        })
}
