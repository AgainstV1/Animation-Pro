package com.animationpro

import org.junit.Assert.assertTrue
import org.junit.Test

class RendererTest {

    @Test
    fun cubeRendersVisiblePixels() {
        val scene = Scene()
        scene.addPrimitive("cube", "Box", floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f), floatArrayOf(1f, 1f, 1f), 2f, floatArrayOf(1f, 0f, 0f))
        val pixels = Renderer.renderFrame(scene, 1, 160, 90)
        val background = 0xFF14141A.toInt()
        val lit = pixels.count { it != background }
        assertTrue("cube should cover some pixels, got $lit", lit > 200)
    }

    @Test
    fun emptySceneIsBackgroundOnly() {
        val scene = Scene()
        val pixels = Renderer.renderFrame(scene, 1, 64, 36)
        val background = 0xFF14141A.toInt()
        assertTrue(pixels.all { it == background })
    }

    @Test
    fun keyframedObjectMovesBetweenFrames() {
        val scene = Scene()
        scene.addPrimitive("cube", "Box", floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f), floatArrayOf(1f, 1f, 1f), 1f, floatArrayOf(1f, 1f, 1f))
        scene.keyframeInsert("Box", "location", 1, floatArrayOf(0f, 0f, 0f))
        scene.keyframeInsert("Box", "location", 21, floatArrayOf(6f, 0f, 0f))
        val a = Renderer.renderFrame(scene, 1, 64, 36)
        val b = Renderer.renderFrame(scene, 21, 64, 36)
        assertTrue("frames should differ", !a.contentEquals(b))
    }
}
