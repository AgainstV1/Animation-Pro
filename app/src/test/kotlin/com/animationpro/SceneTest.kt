package com.animationpro

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneTest {

    @Test
    fun addTransformAndKeyframe() {
        val scene = Scene()
        scene.addPrimitive("cube", "Box", floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f), floatArrayOf(1f, 1f, 1f), 1f, floatArrayOf(1f, 0f, 0f))
        assertEquals(1, scene.objects().length())
        scene.transform("Box", floatArrayOf(2f, 0f, 0f), null, null, false)
        val box = scene.findObject("Box")!!
        assertEquals(2f, box.getJSONArray("location").getDouble(0).toFloat(), 0.001f)

        scene.keyframeInsert("Box", "location", 1, floatArrayOf(0f, 0f, 0f))
        scene.keyframeInsert("Box", "location", 11, floatArrayOf(10f, 0f, 0f))

        val (locAt6, _, _) = scene.transformAt(box, 6)
        assertEquals(5f, locAt6[0], 0.01f)

        val (locAt1, _, _) = scene.transformAt(box, 1)
        assertEquals(0f, locAt1[0], 0.01f)

        val (locAfter, _, _) = scene.transformAt(box, 50)
        assertEquals(10f, locAfter[0], 0.01f)
    }

    @Test
    fun replaceWithKeepsDefaults() {
        val scene = Scene()
        scene.replaceWith(JSONObject().put("name", "loaded").put("objects", org.json.JSONArray()))
        assertEquals("loaded", scene.json.getString("name"))
        assertTrue(scene.json.has("camera"))
        assertTrue(scene.json.has("lights"))
        assertTrue(scene.json.has("keyframes"))
    }

    @Test
    fun toolsCreateRenderableScene() {
        val scene = Scene()
        val dir = java.io.File(System.getProperty("java.io.tmpdir"), "ap-test")
        Tools.call(scene, "scene_create_primitive", JSONObject().put("type", "sphere").put("name", "Ball"), dir)
        val res = Tools.call(scene, "scene_inspect", JSONObject(), dir)
        assertTrue(res.getJSONArray("content").getJSONObject(0).getString("text").contains("Ball"))
        assertEquals(1, scene.objects().length())
    }
}
