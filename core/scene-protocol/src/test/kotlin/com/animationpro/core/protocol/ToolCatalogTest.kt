package com.animationpro.core.protocol

import com.animationpro.core.model.ErrorCode
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File

class ToolCatalogTest {

    private val expectedToolNames = listOf(
        "get_scene_summary",
        "get_object_details",
        "get_viewport_snapshot",
        "clear_scene",
        "create_collection",
        "add_primitive",
        "add_curve",
        "duplicate_object",
        "delete_object",
        "reparent_object",
        "set_transform",
        "set_object_flags",
        "edit_mesh_op",
        "add_modifier",
        "update_modifier",
        "create_or_update_material",
        "assign_material",
        "unwrap_uv",
        "add_or_update_light",
        "set_world",
        "add_or_update_camera",
        "create_armature",
        "add_constraint",
        "set_timeline",
        "set_keyframe",
        "delete_keyframes",
        "configure_physics",
        "bake_physics",
        "load_template",
        "render_scene",
        "save_or_export",
        "undo_last",
    )

    @Test
    fun catalogHasExact32UniqueTools() {
        assertThat(ToolCatalog.all).hasSize(32)
        val names = ToolCatalog.all.map { it.name }
        assertThat(names.distinct()).hasSize(32)
        assertThat(names).containsExactlyElementsIn(expectedToolNames).inOrder()
        assertThat(ToolCatalog.byName.size).isEqualTo(32)
        assertThat(ToolCatalog["clear_scene"]!!.isDestructive).isTrue()
        assertThat(ToolCatalog["get_scene_summary"]!!.isMutating).isFalse()
        assertThat(ToolCatalog["render_scene"]!!.isMutating).isFalse()
        assertThat(ToolCatalog["save_or_export"]!!.isMutating).isFalse()
        assertThat(ToolCatalog["undo_last"]!!.isMutating).isFalse()
        assertThat(ToolCatalog["add_or_update_camera"]!!.required).isEmpty()
        assertThat(ToolCatalog["reparent_object"]!!.required).containsExactly("objectId", "parentId")
    }

    @Test
    fun schemasUseStrictSubsetWithoutForbiddenKeywords() {
        val forbidden = setOf("\$ref", "oneOf", "anyOf", "allOf", "if", "then", "else", "patternProperties")

        fun checkNode(path: String, el: JsonElement, expectAdditionalPropsFalse: Boolean) {
            when (el) {
                is JsonObject -> {
                    for (k in el.keys) {
                        assertWithMessage("Forbidden keyword '$k' found at $path").that(k).isNotIn(forbidden)
                    }
                    if (expectAdditionalPropsFalse && (el["type"] as? JsonPrimitive)?.contentOrNull == "object") {
                        assertWithMessage("Missing additionalProperties:false at $path")
                            .that(el["additionalProperties"]?.jsonPrimitive?.boolean)
                            .isFalse()
                    }
                    el.forEach { (k, v) -> checkNode("$path.$k", v, expectAdditionalPropsFalse) }
                }
                is JsonArray -> el.forEachIndexed { idx, v -> checkNode("$path[$idx]", v, expectAdditionalPropsFalse) }
                else -> Unit
            }
        }

        val openAi = ToolCatalog.exportTools(SchemaDialect.OPENAI_COMPAT)
        assertThat(openAi).hasSize(32)
        openAi.forEachIndexed { i, tool ->
            checkNode("openai[$i]", tool, expectAdditionalPropsFalse = true)
        }

        val anthropic = ToolCatalog.exportTools(SchemaDialect.ANTHROPIC)
        assertThat(anthropic).hasSize(32)
        anthropic.forEachIndexed { i, tool ->
            checkNode("anthropic[$i]", tool, expectAdditionalPropsFalse = true)
        }

        val gemini = ToolCatalog.exportTools(SchemaDialect.GEMINI_NATIVE)
        assertThat(gemini).hasSize(32)
        gemini.forEachIndexed { i, tool ->
            checkNode("gemini[$i]", tool, expectAdditionalPropsFalse = false)
            assertNoKey(tool, "additionalProperties", "gemini[$i]")
        }
    }

    @Test
    fun reparentObjectParentIdDialectWireShapes() {
        val openAiReparent = ToolCatalog.exportTools(SchemaDialect.OPENAI_COMPAT)
            .first { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content == "reparent_object" }
            .jsonObject["function"]!!.jsonObject["parameters"]!!.jsonObject["properties"]!!.jsonObject["parentId"]!!.jsonObject
        assertThat(openAiReparent["type"]!!.jsonArray.map { it.jsonPrimitive.content })
            .containsExactly("string", "null").inOrder()

        val anthropicReparent = ToolCatalog.exportTools(SchemaDialect.ANTHROPIC)
            .first { it.jsonObject["name"]!!.jsonPrimitive.content == "reparent_object" }
            .jsonObject["input_schema"]!!.jsonObject["properties"]!!.jsonObject["parentId"]!!.jsonObject
        assertThat(anthropicReparent["type"]!!.jsonArray.map { it.jsonPrimitive.content })
            .containsExactly("string", "null").inOrder()

        val geminiReparent = ToolCatalog.exportTools(SchemaDialect.GEMINI_NATIVE)
            .first { it.jsonObject["name"]!!.jsonPrimitive.content == "reparent_object" }
            .jsonObject["parameters"]!!.jsonObject["properties"]!!.jsonObject["parentId"]!!.jsonObject
        assertThat(geminiReparent["type"]!!.jsonPrimitive.content).isEqualTo("STRING")
        assertThat(geminiReparent["nullable"]!!.jsonPrimitive.boolean).isTrue()
    }

    @Test
    fun catalogAndErrorCodesStaySyncedWithAgentsMd() {
        val agentsPath = System.getProperty("agentsMdPath")
        assertWithMessage("Expected Gradle test task to set systemProperty('agentsMdPath')")
            .that(agentsPath)
            .isNotNull()
        val agentsFile = File(agentsPath!!)
        assertWithMessage("AGENTS.md not found at ${agentsFile.absolutePath}")
            .that(agentsFile.isFile)
            .isTrue()

        val content = agentsFile.readText()
        // Verify all 32 tools appear in the markdown table `| N | `tool_name` |`
        val tableToolRegex = Regex("""^\|\s*\d+\s*\|\s*`([a-z0-9_]+)`\s*\|""", RegexOption.MULTILINE)
        val docTools = tableToolRegex.findAll(content).map { it.groupValues[1] }.toList()
        assertThat(docTools).containsExactlyElementsIn(ToolCatalog.all.map { it.name }).inOrder()

        // Verify all 15 ErrorCodes appear in AGENTS.md ErrorCode section
        val errorCodeRegex = Regex("""^\d+\.\s*`([A-Z_]+)`$""", RegexOption.MULTILINE)
        val docCodes = errorCodeRegex.findAll(content).map { it.groupValues[1] }.toList()
        assertThat(docCodes).containsExactlyElementsIn(ErrorCode.entries.map { it.name }).inOrder()
    }

    private fun assertNoKey(el: JsonElement, forbiddenKey: String, path: String) {
        when (el) {
            is JsonObject -> {
                assertWithMessage("Key '$forbiddenKey' must be stripped in Gemini dialect at $path")
                    .that(el.containsKey(forbiddenKey))
                    .isFalse()
                el.forEach { (k, v) -> assertNoKey(v, forbiddenKey, "$path.$k") }
            }
            is JsonArray -> el.forEachIndexed { i, v -> assertNoKey(v, forbiddenKey, "$path[$i]") }
            else -> Unit
        }
    }
}
