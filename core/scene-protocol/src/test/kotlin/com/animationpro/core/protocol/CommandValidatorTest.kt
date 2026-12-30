package com.animationpro.core.protocol

import com.animationpro.core.model.ErrorCode
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class CommandValidatorTest {

    @Test
    fun rejectsMalformedEnvelopeAndInvalidCommandIdsAndSources() {
        assertInvalidJson("{not json", ErrorCode.INVALID_ARGUMENT)
        assertInvalidJson("[]", ErrorCode.INVALID_ARGUMENT)
        assertInvalidJson(
            """{"commandId":"c1","extra":1,"tool":"get_scene_summary","arguments":{}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"","tool":"get_scene_summary","arguments":{}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"${"a".repeat(65)}","tool":"get_scene_summary","arguments":{}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c\n1","tool":"get_scene_summary","arguments":{}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1","source":"hacked","tool":"get_scene_summary","arguments":{}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"exec_python","arguments":{}}""",
            ErrorCode.UNSUPPORTED_TOOL,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"get_scene_summary","arguments":{"unknown":true}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
    }

    @Test
    fun rejectsNonFiniteNumbersAndStrictTypeMismatches() {
        assertInvalidJson(
            """{"commandId":"c1","tool":"set_transform","arguments":{"objectId":"obj_1","location":[NaN,0,0]}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"set_transform","arguments":{"objectId":"obj_1","location":[0,Infinity,0]}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"set_transform","arguments":{"objectId":"obj_1","location":[0,0,-Infinity]}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        // Direct JsonObject with NaN primitive
        val nanCmd = SceneCommand(
            commandId = "c1",
            tool = "set_transform",
            arguments = buildJsonObject {
                put("objectId", "obj_1")
                put("location", JsonArray(listOf(JsonPrimitive(Double.NaN), JsonPrimitive(0.0), JsonPrimitive(0.0))))
            },
        )
        assertInvalid(nanCmd, ErrorCode.INVALID_ARGUMENT)

        // String where number expected, float where int expected, boolean where int expected
        assertInvalidJson(
            """{"commandId":"c1","tool":"get_scene_summary","arguments":{"maxObjects":"10"}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"get_scene_summary","arguments":{"maxObjects":10.5}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"get_scene_summary","arguments":{"maxObjects":true}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
    }

    @Test
    fun validatesNumericBoundsEnumsAndArraySizes() {
        assertValidJson("""{"commandId":"c1","tool":"get_scene_summary","arguments":{"maxObjects":1}}""")
        assertValidJson("""{"commandId":"c1","tool":"get_scene_summary","arguments":{"maxObjects":200}}""")
        assertInvalidJson("""{"commandId":"c1","tool":"get_scene_summary","arguments":{"maxObjects":0}}""", ErrorCode.INVALID_ARGUMENT)
        assertInvalidJson("""{"commandId":"c1","tool":"get_scene_summary","arguments":{"maxObjects":201}}""", ErrorCode.INVALID_ARGUMENT)

        val badEnum = CommandValidator.validateJson(
            """{"commandId":"c1","tool":"add_primitive","arguments":{"primitive":"teapot"}}""",
        ) as ValidationResult.Invalid
        assertThat(badEnum.code).isEqualTo(ErrorCode.INVALID_ARGUMENT)
        assertThat(badEnum.message).contains("cube")
        assertThat(badEnum.message).contains("text_3d")

        // text_3d requires non-empty text
        assertInvalidJson("""{"commandId":"c1","tool":"add_primitive","arguments":{"primitive":"text_3d"}}""", ErrorCode.INVALID_ARGUMENT)
        assertInvalidJson("""{"commandId":"c1","tool":"add_primitive","arguments":{"primitive":"text_3d","text":"   "}}""", ErrorCode.INVALID_ARGUMENT)
        assertValidJson("""{"commandId":"c1","tool":"add_primitive","arguments":{"primitive":"text_3d","text":"Hello 3D"}}""")

        // add_curve requires minItems: 2
        assertInvalidJson(
            """{"commandId":"c1","tool":"add_curve","arguments":{"points":[{"pos":[0,0,0]}]}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertValidJson(
            """{"commandId":"c1","tool":"add_curve","arguments":{"points":[{"pos":[0,0,0]},{"pos":[1,2,3]}]}}""",
        )
    }

    @Test
    fun validatesReparentObjectNullableParentId() {
        assertInvalidJson(
            """{"commandId":"c1","tool":"reparent_object","arguments":{"objectId":"obj_1"}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"reparent_object","arguments":{"objectId":"obj_1","parentId":""}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"reparent_object","arguments":{"objectId":"obj_1","parentId":"   "}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertValidJson(
            """{"commandId":"c1","tool":"reparent_object","arguments":{"objectId":"obj_1","parentId":null,"keepWorldTransform":true}}""",
        )
        assertValidJson(
            """{"commandId":"c1","tool":"reparent_object","arguments":{"objectId":"obj_1","parentId":"obj_parent"}}""",
        )
    }

    @Test
    fun validatesPolymorphicParamsAndUpdateModifierActionGating() {
        // Valid subsurf params
        assertValidJson(
            """{"commandId":"c1","tool":"add_modifier","arguments":{"objectId":"obj_1","type":"subsurf","params":{"levels":2,"renderLevels":3}}}""",
        )
        // Cross-variant key rejected
        assertInvalidJson(
            """{"commandId":"c1","tool":"add_modifier","arguments":{"objectId":"obj_1","type":"subsurf","params":{"ratio":0.5}}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        // Valid physics particles vs cross-variant cloth key
        assertValidJson(
            """{"commandId":"c1","tool":"configure_physics","arguments":{"objectId":"obj_1","kind":"particles","config":{"maxParticles":500,"emitRate":50}}}""",
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"configure_physics","arguments":{"objectId":"obj_1","kind":"particles","config":{"stiffness":0.5}}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        // update_modifier action gating
        assertInvalidJson(
            """{"commandId":"c1","tool":"update_modifier","arguments":{"objectId":"obj_1","modifierId":"m1","action":"remove","params":{"levels":1}}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"update_modifier","arguments":{"objectId":"obj_1","modifierId":"m1","action":"update"}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertValidJson(
            """{"commandId":"c1","tool":"update_modifier","arguments":{"objectId":"obj_1","modifierId":"m1","action":"update","viewportEnabled":false}}""",
        )
    }

    @Test
    fun validatesKeyframePropertiesAndScalarBareOrArrayValues() {
        // Bare scalar and [v] both accepted
        assertValidJson(
            """{"commandId":"c1","tool":"set_keyframe","arguments":{"targetId":"obj_1","property":"fov","frame":10,"value":45}}""",
        )
        assertValidJson(
            """{"commandId":"c1","tool":"set_keyframe","arguments":{"targetId":"obj_1","property":"fov","frame":10,"value":[45]}}""",
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"set_keyframe","arguments":{"targetId":"obj_1","property":"fov","frame":10,"value":[200]}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        // Vec3 and dynamic bone rotation
        assertValidJson(
            """{"commandId":"c1","tool":"set_keyframe","arguments":{"targetId":"arm_1","property":"bone.leg_L.rotationDeg","frame":5,"value":[10,0,-5]}}""",
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"set_keyframe","arguments":{"targetId":"arm_1","property":"location","frame":5,"value":[1,2]}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        // RGBA color
        assertValidJson(
            """{"commandId":"c1","tool":"set_keyframe","arguments":{"targetId":"mat_1","property":"baseColor","frame":0,"value":[1,0.5,0,1]}}""",
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"set_keyframe","arguments":{"targetId":"mat_1","property":"baseColor","frame":0,"value":[1.2,0,0,1]}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        // Disallowed property
        assertInvalidJson(
            """{"commandId":"c1","tool":"set_keyframe","arguments":{"targetId":"obj_1","property":"__proto__.x","frame":0,"value":[1]}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        // Dynamic shapeKey & modifier properties
        assertValidJson(
            """{"commandId":"c1","tool":"set_keyframe","arguments":{"targetId":"obj_1","property":"shapeKey.smile","frame":12,"value":0.75}}""",
        )
        assertValidJson(
            """{"commandId":"c1","tool":"set_keyframe","arguments":{"targetId":"obj_1","property":"modifier.wave_1.phase","frame":24,"value":[3.14]}}""",
        )
    }

    @Test
    fun validatesCrossFieldInvariantsAndArmatureHierarchy() {
        // Light cones
        assertInvalidJson(
            """{"commandId":"c1","tool":"add_or_update_light","arguments":{"type":"spot","innerConeDeg":45,"outerConeDeg":45}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertValidJson(
            """{"commandId":"c1","tool":"add_or_update_light","arguments":{"type":"spot","innerConeDeg":20,"outerConeDeg":45}}""",
        )
        // Camera optional cameraId & near/far
        assertValidJson("""{"commandId":"c1","tool":"add_or_update_camera","arguments":{"focalLengthMm":50}}""")
        assertInvalidJson(
            """{"commandId":"c1","tool":"add_or_update_camera","arguments":{"near":5,"far":5}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        // Armature duplicate ID, missing parent, cycle
        assertInvalidJson(
            """{"commandId":"c1","tool":"create_armature","arguments":{"name":"Rig","bones":[{"id":"b1","name":"B1","head":[0,0,0],"tail":[0,1,0]},{"id":"b1","name":"B2","head":[0,1,0],"tail":[0,2,0]}]}}""",
            ErrorCode.DUPLICATE_ID,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"create_armature","arguments":{"name":"Rig","bones":[{"id":"b1","name":"B1","head":[0,0,0],"tail":[0,1,0],"parentBoneId":"missing"}]}}""",
            ErrorCode.NOT_FOUND,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"create_armature","arguments":{"name":"Rig","bones":[{"id":"b1","name":"B1","head":[0,0,0],"tail":[0,1,0],"parentBoneId":"b2"},{"id":"b2","name":"B2","head":[0,1,0],"tail":[0,2,0],"parentBoneId":"b1"}]}}""",
            ErrorCode.PARENT_CYCLE,
        )
        // Constraint targetId required except limit_transform
        assertInvalidJson(
            """{"commandId":"c1","tool":"add_constraint","arguments":{"objectId":"obj_1","type":"track_to"}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertValidJson(
            """{"commandId":"c1","tool":"add_constraint","arguments":{"objectId":"obj_1","type":"limit_transform","min":[0,0,0],"max":[1,1,1]}}""",
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"add_constraint","arguments":{"objectId":"obj_1","type":"limit_transform","min":[2,0,0],"max":[1,1,1]}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        // Frame ranges
        assertInvalidJson("""{"commandId":"c1","tool":"set_timeline","arguments":{"startFrame":10,"endFrame":10}}""", ErrorCode.INVALID_ARGUMENT)
        assertInvalidJson("""{"commandId":"c1","tool":"bake_physics","arguments":{"startFrame":20,"endFrame":10}}""", ErrorCode.INVALID_ARGUMENT)
        assertInvalidJson("""{"commandId":"c1","tool":"render_scene","arguments":{"outputType":"png_sequence","startFrame":10,"endFrame":5}}""", ErrorCode.INVALID_ARGUMENT)
        assertValidJson("""{"commandId":"c1","tool":"render_scene","arguments":{"outputType":"png_sequence","startFrame":10,"endFrame":10}}""")
        // undo_last mutual exclusivity
        assertInvalidJson(
            """{"commandId":"c1","tool":"undo_last","arguments":{"steps":1,"batchId":"turn_1"}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
    }

    @Test
    fun pathTraversalGuardBlocksUnsafeFilenames() {
        val unsafe = listOf(
            "../evil.apro",
            "sub/file.apro",
            "sub\\file.apro",
            ".hidden",
            "a..b.apro",
            "file%2eapro",
            "file%2fbad",
            "file%5cbad",
            "C:evil.apro",
            "bad\u0000.apro",
            "",
        )
        unsafe.forEach { name ->
            val res = CommandValidator.validate(
                SceneCommand(
                    commandId = "c1",
                    tool = "save_or_export",
                    arguments = buildJsonObject {
                        put("format", "apro")
                        put("filename", name)
                    },
                ),
            )
            assertThat(res).isInstanceOf(ValidationResult.Invalid::class.java)
            assertThat((res as ValidationResult.Invalid).code).isEqualTo(ErrorCode.INVALID_ARGUMENT)
        }
        assertValidJson("""{"commandId":"c1","tool":"save_or_export","arguments":{"format":"apro","filename":"my_scene-v1.0.apro"}}""")
    }

    @Test
    fun rejectsDeeplyNestedJsonWithoutStackOverflowAndAllowsBracketsInStrings() {
        val deepArray =
            """{"commandId":"c1","tool":"set_transform","arguments":{"objectId":"o1","location":""" +
                "[".repeat(4000) + "1" + "]".repeat(4000) + "}}"
        assertInvalidJson(deepArray, ErrorCode.INVALID_ARGUMENT)

        val deepObject =
            """{"commandId":"c1","tool":"get_scene_summary","arguments":""" +
                """{"a":""" .repeat(70) + "1" + "}".repeat(70) + "}"
        assertInvalidJson(deepObject, ErrorCode.INVALID_ARGUMENT)

        // Brackets & escaped quotes inside a string literal must not trip nesting guard
        val bracketsInString =
            """{"commandId":"c1","tool":"add_primitive","arguments":{"primitive":"text_3d","text":"\\\"${"[".repeat(120)}${"]".repeat(120)}\\\""}}"""
        assertValidJson(bracketsInString)
    }

    @Test
    fun rejectsUntrimmedIds() {
        assertInvalidJson(
            """{"commandId":" c1","tool":"get_scene_summary","arguments":{}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1 ","tool":"get_scene_summary","arguments":{}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1","tool":"delete_object","arguments":{"objectId":" obj_1 "}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
        assertInvalidJson(
            """{"commandId":"c1","batchId":" b1 ","tool":"get_scene_summary","arguments":{}}""",
            ErrorCode.INVALID_ARGUMENT,
        )
    }

    private fun assertValidJson(raw: String) {
        val res = CommandValidator.validateJson(raw)
        assertThat(res).isInstanceOf(ValidationResult.Valid::class.java)
    }

    private fun assertInvalidJson(raw: String, expectedCode: ErrorCode) {
        val res = CommandValidator.validateJson(raw)
        assertThat(res).isInstanceOf(ValidationResult.Invalid::class.java)
        assertThat((res as ValidationResult.Invalid).code).isEqualTo(expectedCode)
    }

    private fun assertInvalid(cmd: SceneCommand, expectedCode: ErrorCode) {
        val res = CommandValidator.validate(cmd)
        assertThat(res).isInstanceOf(ValidationResult.Invalid::class.java)
        assertThat((res as ValidationResult.Invalid).code).isEqualTo(expectedCode)
    }
}
