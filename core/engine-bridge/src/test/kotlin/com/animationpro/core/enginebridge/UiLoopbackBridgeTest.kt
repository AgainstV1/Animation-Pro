package com.animationpro.core.enginebridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UiLoopbackBridgeTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient()
    private val mediaType = "application/json; charset=utf-8".toMediaType()
    private val calls = mutableListOf<String>()

    private lateinit var bridge: UiLoopbackBridge
    private var port: Int = 0

    @Before
    fun setUp() {
        calls.clear()
        val handler = object : UiActionHandler {
            override fun setWorkspace(workspace: String): JsonObject {
                calls += "setWorkspace:$workspace"
                return buildJsonObject { put("workspace", workspace) }
            }

            override fun togglePanel(panel: String, visible: Boolean, tab: String?): JsonObject {
                calls += "togglePanel:$panel:$visible:$tab"
                return buildJsonObject {
                    put("panel", panel)
                    put("visible", visible)
                }
            }

            override fun setAiDrawer(visible: Boolean, promptPrefill: String?): JsonObject {
                calls += "setAiDrawer:$visible:$promptPrefill"
                return buildJsonObject { put("visible", visible) }
            }

            override fun selectObject(objectName: String): JsonObject {
                calls += "selectObject:$objectName"
                return buildJsonObject { put("selected", objectName) }
            }

            override fun setFrame(frame: Int): JsonObject {
                calls += "setFrame:$frame"
                return buildJsonObject { put("frame", frame) }
            }

            override fun playbackControl(action: String): JsonObject {
                calls += "playbackControl:$action"
                return buildJsonObject { put("action", action) }
            }

            override fun setShadingMode(shadingMode: String): JsonObject {
                calls += "setShadingMode:$shadingMode"
                return buildJsonObject { put("shading_mode", shadingMode) }
            }

            override fun setTheme(theme: String): JsonObject {
                calls += "setTheme:$theme"
                return buildJsonObject { put("theme", theme) }
            }

            override fun getState(): JsonObject {
                calls += "getState"
                return buildJsonObject {
                    put("workspace", "layout")
                    put("playing", false)
                }
            }
        }
        bridge = UiLoopbackBridge(handler = handler, token = "secret-ui-bridge-token")
        port = bridge.start()
    }

    @After
    fun tearDown() {
        bridge.close()
    }

    private fun post(body: String, token: String? = "secret-ui-bridge-token", path: String = "/internal/ui") =
        http.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port$path")
                .apply {
                    if (token != null) header("Authorization", "Bearer $token")
                }
                .post(body.toRequestBody(mediaType))
                .build(),
        ).execute()

    @Test
    fun rejectsMissingOrBadTokenWith401() {
        post("""{"action":"ui_get_state","params":{}}""", token = null).use {
            assertEquals(401, it.code)
            assertEquals("Bearer", it.header("WWW-Authenticate"))
        }
        post("""{"action":"ui_get_state","params":{}}""", token = "wrong-token").use {
            assertEquals(401, it.code)
        }
        assertTrue(calls.isEmpty())
    }

    @Test
    fun rejectsWrongPathAndGetMethod() {
        post("""{"action":"ui_get_state"}""", path = "/wrong").use {
            assertEquals(404, it.code)
        }
        http.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port/internal/ui")
                .header("Authorization", "Bearer secret-ui-bridge-token")
                .get()
                .build(),
        ).execute().use {
            assertEquals(405, it.code)
        }
    }

    @Test
    fun dispatchesAllNineUiActions() {
        val requests = listOf(
            """{"action":"ui_set_workspace","params":{"workspace":"animation"}}""",
            """{"action":"ui_toggle_panel","params":{"panel":"inspector","visible":true,"tab":"render"}}""",
            """{"action":"ui_set_ai_drawer","params":{"visible":true,"prompt_prefill":"bounce ball"}}""",
            """{"action":"ui_select_object","params":{"object_name":"HeroCube"}}""",
            """{"action":"ui_set_frame","params":{"frame":42}}""",
            """{"action":"ui_playback_control","params":{"action":"play"}}""",
            """{"action":"ui_set_shading_mode","params":{"shading_mode":"material_preview"}}""",
            """{"action":"ui_set_theme","params":{"theme":"dark_high_contrast"}}""",
            """{"action":"ui_get_state","params":{}}""",
        )

        for (reqBody in requests) {
            post(reqBody).use { resp ->
                assertEquals(200, resp.code)
                val parsed = json.parseToJsonElement(resp.body!!.string()).jsonObject
                assertTrue(parsed["ok"]!!.jsonPrimitive.boolean)
            }
        }

        assertEquals(
            listOf(
                "setWorkspace:animation",
                "togglePanel:inspector:true:render",
                "setAiDrawer:true:bounce ball",
                "selectObject:HeroCube",
                "setFrame:42",
                "playbackControl:play",
                "setShadingMode:material_preview",
                "setTheme:dark_high_contrast",
                "getState",
            ),
            calls,
        )
    }
}
