package com.animationpro.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test

class StudioEnumsTest {
    private val json = Json

    @Test
    fun errorCodeMatchesExact15ContractEntries() {
        val expected = listOf(
            "OK",
            "INVALID_ARGUMENT",
            "NOT_FOUND",
            "DUPLICATE_ID",
            "PARENT_CYCLE",
            "SHADER_CYCLE",
            "CONSTRAINT_CYCLE",
            "TOPOLOGY_MISMATCH",
            "POLY_BUDGET_EXCEEDED",
            "CSG_NON_MANIFOLD",
            "UNSUPPORTED_TOOL",
            "CANCELLED",
            "OUT_OF_MEMORY",
            "IO_ERROR",
            "RENDER_ERROR",
        )
        assertThat(ErrorCode.entries).hasSize(15)
        assertThat(ErrorCode.entries.map { it.name }).containsExactlyElementsIn(expected).inOrder()
        assertThat(ErrorCode.OK.isSuccess).isTrue()
        ErrorCode.entries.filter { it != ErrorCode.OK }.forEach {
            assertThat(it.isSuccess).isFalse()
        }
    }

    @Test
    fun studioEnumsSerializeWithExpectedNames() {
        assertThat(ObjectType.entries).hasSize(7)
        assertThat(json.encodeToString(ObjectType.MESH)).isEqualTo("\"mesh\"")
        assertThat(json.encodeToString(ObjectType.CAMERA)).isEqualTo("\"camera\"")
        assertThat(json.encodeToString(ObjectType.PARTICLE)).isEqualTo("\"particle\"")

        assertThat(ShadingMode.entries).containsExactly(
            ShadingMode.WIREFRAME,
            ShadingMode.SOLID,
            ShadingMode.MATERIAL_PREVIEW,
            ShadingMode.RENDERED,
        )
        assertThat(InteractionMode.entries).containsExactly(
            InteractionMode.OBJECT,
            InteractionMode.EDIT,
            InteractionMode.SCULPT,
            InteractionMode.POSE,
        )
        assertThat(ToolId.entries.size).isAtLeast(10)
        assertThat(json.encodeToString(ToolId.ADD_PRIMITIVE)).isEqualTo("\"add_primitive\"")
    }
}
