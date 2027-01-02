package com.animationpro

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Pure-Kotlin software rasterizer: flat-shaded triangles with a z-buffer. No Android deps. */
object Renderer {

    fun renderFrame(scene: Scene, frame: Int, width: Int, height: Int): IntArray {
        val pixels = IntArray(width * height)
        val depth = FloatArray(width * height)

        // dark studio backdrop
        for (i in pixels.indices) pixels[i] = 0xFF14141A.toInt()

        val cam = scene.json.optJSONObject("camera") ?: JSONObject()
        val eye = cam.vec("position", floatArrayOf(4f, 3f, 6f))
        val target = cam.vec("target", floatArrayOf(0f, 0f, 0f))
        val fovDeg = cam.optDouble("fov", 50.0).toFloat()

        val f = normalize(sub(target, eye))
        var r = normalize(cross(f, floatArrayOf(0f, 1f, 0f)))
        if (r[0].isNaN()) r = floatArrayOf(1f, 0f, 0f)
        val u = cross(r, f)

        val tanY = tan(Math.toRadians(fovDeg.toDouble()) / 2.0).toFloat()
        val tanX = tanY * (width.toFloat() / height.toFloat())

        val lights = scene.lights()
        val lightList = ArrayList<Light>()
        for (i in 0 until lights.length()) {
            val l = lights.getJSONObject(i)
            lightList.add(
                Light(
                    type = l.optString("type", "sun"),
                    position = l.vec("position", floatArrayOf(0f, 5f, 0f)),
                    direction = normalize(l.vec("direction", floatArrayOf(-0.5f, -1f, -0.3f))),
                    color = l.vec("color", floatArrayOf(1f, 1f, 1f)),
                    intensity = l.optDouble("intensity", 1.0).toFloat(),
                )
            )
        }

        val objects = scene.objects()
        for (i in 0 until objects.length()) {
            val obj = objects.getJSONObject(i)
            val (loc, rotDeg, scl) = scene.transformAt(obj, frame)
            val type = obj.optString("type", "cube")
            val size = obj.optDouble("size", 1.0).toFloat()
            val mesh = meshFor(type, size)
            val color = obj.vec("color", floatArrayOf(0.8f, 0.8f, 0.8f))
            val emissive = obj.vec("emissive", floatArrayOf(0f, 0f, 0f))

            val m = modelMatrix(loc, rotDeg, scl)
            val triCount = mesh.size / 9
            for (t in 0 until triCount) {
                val b = t * 9
                val a = transformPoint(m, mesh[b], mesh[b + 1], mesh[b + 2])
                val bb = transformPoint(m, mesh[b + 3], mesh[b + 4], mesh[b + 5])
                val c = transformPoint(m, mesh[b + 6], mesh[b + 7], mesh[b + 8])

                var n = normalize(cross(sub(bb, a), sub(c, a)))
                if (n[0].isNaN()) continue
                val toEye = normalize(sub(eye, a))
                if (dot(n, toEye) < 0f) n = floatArrayOf(-n[0], -n[1], -n[2])

                var shade = 0.22f
                for (l in lightList) {
                    val ldir = if (l.type == "point") normalize(sub(l.position, a)) else floatArrayOf(-l.direction[0], -l.direction[1], -l.direction[2])
                    val ndl = max(0f, dot(n, ldir))
                    shade += ndl * l.intensity
                }

                val cr = clamp01(color[0] * shade + emissive[0])
                val cg = clamp01(color[1] * shade + emissive[1])
                val cb = clamp01(color[2] * shade + emissive[2])
                val argb = (0xFF shl 24) or ((cr * 255).toInt() shl 16) or ((cg * 255).toInt() shl 8) or (cb * 255).toInt()

                val p0 = project(a, eye, f, r, u, tanX, tanY, width, height) ?: continue
                val p1 = project(bb, eye, f, r, u, tanX, tanY, width, height) ?: continue
                val p2 = project(c, eye, f, r, u, tanX, tanY, width, height) ?: continue

                rasterize(pixels, depth, width, height, p0, p1, p2, argb)
            }
        }
        return pixels
    }

    private class Light(val type: String, val position: FloatArray, val direction: FloatArray, val color: FloatArray, val intensity: Float)

    private class Projected(val x: Float, val y: Float, val invW: Float)

    private fun project(
        p: FloatArray, eye: FloatArray, f: FloatArray, r: FloatArray, u: FloatArray,
        tanX: Float, tanY: Float, w: Int, h: Int,
    ): Projected? {
        val d = dot(sub(p, eye), f)
        if (d <= 0.05f) return null
        val x = dot(sub(p, eye), r) / (d * tanX)
        val y = dot(sub(p, eye), u) / (d * tanY)
        return Projected(
            x = (x * 0.5f + 0.5f) * w,
            y = (0.5f - y * 0.5f) * h,
            invW = 1f / d,
        )
    }

    private fun rasterize(pixels: IntArray, depth: FloatArray, w: Int, h: Int, p0: Projected, p1: Projected, p2: Projected, argb: Int) {
        val minX = max(0, kotlin.math.floor(min(p0.x, min(p1.x, p2.x)).toDouble()).toInt())
        val maxX = min(w - 1, kotlin.math.ceil(max(p0.x, max(p1.x, p2.x)).toDouble()).toInt())
        val minY = max(0, kotlin.math.floor(min(p0.y, min(p1.y, p2.y)).toDouble()).toInt())
        val maxY = min(h - 1, kotlin.math.ceil(max(p0.y, max(p1.y, p2.y)).toDouble()).toInt())
        if (minX > maxX || minY > maxY) return

        val area = edge(p0.x, p0.y, p1.x, p1.y, p2.x, p2.y)
        if (abs(area) < 0.0001f) return

        for (y in minY..maxY) {
            for (x in minX..maxX) {
                val px = x + 0.5f
                val py = y + 0.5f
                val w0 = edge(p1.x, p1.y, p2.x, p2.y, px, py)
                val w1 = edge(p2.x, p2.y, p0.x, p0.y, px, py)
                val w2 = edge(p0.x, p0.y, p1.x, p1.y, px, py)
                val inside = if (area > 0) (w0 >= 0 && w1 >= 0 && w2 >= 0) else (w0 <= 0 && w1 <= 0 && w2 <= 0)
                if (!inside) continue
                val inv = (w0 * p0.invW + w1 * p1.invW + w2 * p2.invW) / area
                val idx = y * w + x
                if (inv > depth[idx]) {
                    depth[idx] = inv
                    pixels[idx] = argb
                }
            }
        }
    }

    private fun edge(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Float =
        (cx - ax) * (by - ay) - (cy - ay) * (bx - ax)

    private fun clamp01(v: Float): Float = if (v < 0f) 0f else if (v > 1f) 1f else v

    private fun sub(a: FloatArray, b: FloatArray) = floatArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    )

    private fun normalize(v: FloatArray): FloatArray {
        val len = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (len < 1e-6f) return floatArrayOf(0f, 0f, 0f)
        return floatArrayOf(v[0] / len, v[1] / len, v[2] / len)
    }

    /** 3x3 rotation (deg, XYZ order) + scale + translation. */
    private fun modelMatrix(loc: FloatArray, rotDeg: FloatArray, scl: FloatArray): FloatArray {
        val rx = Math.toRadians(rotDeg[0].toDouble())
        val ry = Math.toRadians(rotDeg[1].toDouble())
        val rz = Math.toRadians(rotDeg[2].toDouble())
        val cx = cos(rx); val sx = sin(rx)
        val cy = cos(ry); val sy = sin(ry)
        val cz = cos(rz); val sz = sin(rz)
        // R = Rz * Ry * Rx
        val r00 = (cz * cy).toFloat()
        val r01 = (cz * sy * sx - sz * cx).toFloat()
        val r02 = (cz * sy * cx + sz * sx).toFloat()
        val r10 = (sz * cy).toFloat()
        val r11 = (sz * sy * sx + cz * cx).toFloat()
        val r12 = (sz * sy * cx - cz * sx).toFloat()
        val r20 = (-sy).toFloat()
        val r21 = (cy * sx).toFloat()
        val r22 = (cy * cx).toFloat()
        return floatArrayOf(
            r00 * scl[0], r01 * scl[1], r02 * scl[2], loc[0],
            r10 * scl[0], r11 * scl[1], r12 * scl[2], loc[1],
            r20 * scl[0], r21 * scl[1], r22 * scl[2], loc[2],
        )
    }

    private fun transformPoint(m: FloatArray, x: Float, y: Float, z: Float): FloatArray = floatArrayOf(
        m[0] * x + m[1] * y + m[2] * z + m[3],
        m[4] * x + m[5] * y + m[6] * z + m[7],
        m[8] * x + m[9] * y + m[10] * z + m[11],
    )

    // ------------------------------------------------------------------ meshes
    private fun quad(out: MutableList<Float>, a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray) {
        out.add(a[0]); out.add(a[1]); out.add(a[2])
        out.add(b[0]); out.add(b[1]); out.add(b[2])
        out.add(c[0]); out.add(c[1]); out.add(c[2])
        out.add(a[0]); out.add(a[1]); out.add(a[2])
        out.add(c[0]); out.add(c[1]); out.add(c[2])
        out.add(d[0]); out.add(d[1]); out.add(d[2])
    }

    fun meshFor(type: String, size: Float): FloatArray {
        val out = ArrayList<Float>()
        val h = size / 2f
        when (type) {
            "plane" -> quad(out,
                floatArrayOf(-h, 0f, -h), floatArrayOf(h, 0f, -h),
                floatArrayOf(h, 0f, h), floatArrayOf(-h, 0f, h))
            "sphere", "uv_sphere" -> {
                val rings = 10
                val sectors = 16
                val r = h
                for (i in 0 until rings) {
                    val t0 = Math.PI * i / rings
                    val t1 = Math.PI * (i + 1) / rings
                    for (j in 0 until sectors) {
                        val p0 = 2 * Math.PI * j / sectors
                        val p1 = 2 * Math.PI * (j + 1) / sectors
                        val a = spherePoint(r, t0, p0); val b = spherePoint(r, t1, p0)
                        val c = spherePoint(r, t1, p1); val d = spherePoint(r, t0, p1)
                        quad(out, a, b, c, d)
                    }
                }
            }
            "cylinder" -> {
                val sectors = 16
                val r = h
                for (j in 0 until sectors) {
                    val a0 = 2 * Math.PI * j / sectors
                    val a1 = 2 * Math.PI * (j + 1) / sectors
                    val p0 = floatArrayOf((r * cos(a0)).toFloat(), -h, (r * sin(a0)).toFloat())
                    val p1 = floatArrayOf((r * cos(a1)).toFloat(), -h, (r * sin(a1)).toFloat())
                    val p2 = floatArrayOf((r * cos(a1)).toFloat(), h, (r * sin(a1)).toFloat())
                    val p3 = floatArrayOf((r * cos(a0)).toFloat(), h, (r * sin(a0)).toFloat())
                    quad(out, p0, p1, p2, p3)
                    // caps
                    val top = floatArrayOf(0f, h, 0f)
                    val bot = floatArrayOf(0f, -h, 0f)
                    out.add(top[0]); out.add(top[1]); out.add(top[2]); out.add(p2[0]); out.add(p2[1]); out.add(p2[2]); out.add(p3[0]); out.add(p3[1]); out.add(p3[2])
                    out.add(bot[0]); out.add(bot[1]); out.add(bot[2]); out.add(p1[0]); out.add(p1[1]); out.add(p1[2]); out.add(p0[0]); out.add(p0[1]); out.add(p0[2])
                }
            }
            "cone" -> {
                val sectors = 16
                val r = h
                val apex = floatArrayOf(0f, h, 0f)
                for (j in 0 until sectors) {
                    val a0 = 2 * Math.PI * j / sectors
                    val a1 = 2 * Math.PI * (j + 1) / sectors
                    val p0 = floatArrayOf((r * cos(a0)).toFloat(), -h, (r * sin(a0)).toFloat())
                    val p1 = floatArrayOf((r * cos(a1)).toFloat(), -h, (r * sin(a1)).toFloat())
                    out.add(apex[0]); out.add(apex[1]); out.add(apex[2])
                    out.add(p1[0]); out.add(p1[1]); out.add(p1[2])
                    out.add(p0[0]); out.add(p0[1]); out.add(p0[2])
                    val base = floatArrayOf(0f, -h, 0f)
                    out.add(base[0]); out.add(base[1]); out.add(base[2])
                    out.add(p0[0]); out.add(p0[1]); out.add(p0[2])
                    out.add(p1[0]); out.add(p1[1]); out.add(p1[2])
                }
            }
            "torus" -> {
                val rings = 14
                val sides = 10
                val bigR = size * 0.35f
                val smallR = size * 0.15f
                for (i in 0 until rings) {
                    val u0 = 2 * Math.PI * i / rings
                    val u1 = 2 * Math.PI * (i + 1) / rings
                    for (j in 0 until sides) {
                        val v0 = 2 * Math.PI * j / sides
                        val v1 = 2 * Math.PI * (j + 1) / sides
                        quad(out, torusPoint(bigR, smallR, u0, v0), torusPoint(bigR, smallR, u1, v0),
                            torusPoint(bigR, smallR, u1, v1), torusPoint(bigR, smallR, u0, v1))
                    }
                }
            }
            else -> { // cube
                val c = listOf(
                    floatArrayOf(-h, -h, -h), floatArrayOf(h, -h, -h), floatArrayOf(h, h, -h), floatArrayOf(-h, h, -h),
                    floatArrayOf(-h, -h, h), floatArrayOf(h, -h, h), floatArrayOf(h, h, h), floatArrayOf(-h, h, h),
                )
                quad(out, c[4], c[5], c[6], c[7]) // +Z
                quad(out, c[1], c[0], c[3], c[2]) // -Z
                quad(out, c[5], c[1], c[2], c[6]) // +X
                quad(out, c[0], c[4], c[7], c[3]) // -X
                quad(out, c[7], c[6], c[2], c[3]) // +Y
                quad(out, c[0], c[1], c[5], c[4]) // -Y
            }
        }
        return out.toFloatArray()
    }

    private fun spherePoint(r: Float, theta: Double, phi: Double): FloatArray = floatArrayOf(
        (r * sin(theta) * cos(phi)).toFloat(),
        (r * cos(theta)).toFloat(),
        (r * sin(theta) * sin(phi)).toFloat(),
    )

    private fun torusPoint(bigR: Float, smallR: Float, u: Double, v: Double): FloatArray = floatArrayOf(
        ((bigR + smallR * cos(v)) * cos(u)).toFloat(),
        (smallR * sin(v)).toFloat(),
        ((bigR + smallR * cos(v)) * sin(u)).toFloat(),
    )
}
