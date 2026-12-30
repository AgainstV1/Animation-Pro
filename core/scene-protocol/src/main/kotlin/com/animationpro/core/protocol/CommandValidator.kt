package com.animationpro.core.protocol

import com.animationpro.core.model.ErrorCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.floor

/**
 * Result of validating a [SceneCommand] envelope and arguments against [ToolCatalog].
 */
sealed class ValidationResult {
    data class Valid(val command: SceneCommand) : ValidationResult()
    data class Invalid(
        val commandId: String,
        val tool: String,
        val code: ErrorCode,
        val message: String,
    ) : ValidationResult() {
        fun toCommandResult(): CommandResult =
            CommandResult.failure(commandId = commandId, tool = tool, code = code, message = message)
    }
}

/**
 * Strict validator enforcing:
 * - non-lenient JSON envelope parsing (rejects `NaN`/`Infinity` and unknown envelope keys)
 * - exact 32-tool schemas (`additionalProperties: false`, types, bounds, enums, array sizes)
 * - nullable `reparent_object.parentId` semantics
 * - polymorphic discriminator checks (`add_modifier.params`, `configure_physics.config`)
 * - dynamic `set_keyframe.property` allowlist and arity/range rules (bare scalar OR `[v]`)
 * - cross-field invariants (cones, near/far, armature DAG cycles, frame ranges, undo exclusivity)
 * - strict path traversal guard on `save_or_export.filename`
 */
object CommandValidator {

    val strictJson: Json = Json {
        isLenient = false
        allowSpecialFloatingPointValues = false
        ignoreUnknownKeys = false
        explicitNulls = true
    }

    private val envelopeKeys = setOf("commandId", "batchId", "source", "tool", "arguments")
    private val validSources = setOf("manual", "ai_agent", "template", "undo_redo")
    private val safeFilenameRegex = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
    private val shapeKeyPropertyRegex = Regex("^shapeKey\\.[A-Za-z0-9_.-]{1,64}$")
    private val modifierPropertyRegex = Regex("^modifier\\.[A-Za-z0-9_-]{1,64}\\.[A-Za-z][A-Za-z0-9_]{0,63}$")
    private val boneRotationPropertyRegex = Regex("^bone\\.[A-Za-z0-9_-]{1,64}\\.rotationDeg$")

    private val scalarFixedProperties = mapOf(
        "fov" to (1.0 to 179.0),
        "energy" to (0.0 to 100000.0),
        "emissionStrength" to (0.0 to 200.0),
        "followPathOffset" to (0.0 to 1.0),
    )
    private val vec3FixedProperties = setOf("location", "rotationDeg", "scale")
    private val rgbaFixedProperties = setOf("baseColor")

    private val idFieldNames = setOf(
        "objectId", "collectionId", "parentCollectionId", "materialId",
        "lightId", "cameraId", "modifierId", "targetId", "bindMeshId",
        "id", "parentBoneId", "boneId", "poleId", "offsetObjectId",
        "targetObjectId", "batchId", "commandId",
    )

    private val nonEmptyTrimmedNames = setOf("name", "text")

    private const val MAX_JSON_NESTING_DEPTH = 64

    fun validateJson(rawJson: String): ValidationResult {
        if (exceedsMaxJsonDepth(rawJson)) {
            return invalid(
                "", "", ErrorCode.INVALID_ARGUMENT,
                "JSON nesting depth exceeds maximum of $MAX_JSON_NESTING_DEPTH",
            )
        }
        val root = try {
            strictJson.parseToJsonElement(rawJson)
        } catch (e: Exception) {
            return invalid("", "", ErrorCode.INVALID_ARGUMENT, "Malformed JSON envelope: ${e.message}")
        }
        val obj = root as? JsonObject
            ?: return invalid("", "", ErrorCode.INVALID_ARGUMENT, "Command envelope must be a JSON object")

        for (key in obj.keys) {
            if (key !in envelopeKeys) {
                return invalid("", "", ErrorCode.INVALID_ARGUMENT, "Unknown envelope field '$key'")
            }
        }

        val commandIdEl = obj["commandId"]
            ?: return invalid("", "", ErrorCode.INVALID_ARGUMENT, "Missing required string 'commandId'")
        val commandId = (commandIdEl as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return invalid("", "", ErrorCode.INVALID_ARGUMENT, "'commandId' must be a string")
        validateId(commandId, "commandId")?.let {
            return invalid(commandId, "", ErrorCode.INVALID_ARGUMENT, it)
        }

        val batchId = obj["batchId"]?.let { el ->
            if (el is JsonNull) {
                null
            } else {
                val s = (el as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: return invalid(commandId, "", ErrorCode.INVALID_ARGUMENT, "'batchId' must be a string")
                validateId(s, "batchId")?.let {
                    return invalid(commandId, "", ErrorCode.INVALID_ARGUMENT, it)
                }
                s
            }
        }

        val source = obj["source"]?.let { el ->
            val s = (el as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: return invalid(commandId, "", ErrorCode.INVALID_ARGUMENT, "'source' must be a string")
            if (s !in validSources) {
                return invalid(
                    commandId, "", ErrorCode.INVALID_ARGUMENT,
                    "Invalid source '$s'; allowed: ${validSources.joinToString(", ")}",
                )
            }
            when (s) {
                "manual" -> CommandSource.MANUAL
                "ai_agent" -> CommandSource.AI_AGENT
                "template" -> CommandSource.TEMPLATE
                else -> CommandSource.UNDO_REDO
            }
        } ?: CommandSource.MANUAL

        val toolEl = obj["tool"]
            ?: return invalid(commandId, "", ErrorCode.INVALID_ARGUMENT, "Missing required string 'tool'")
        val tool = (toolEl as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return invalid(commandId, "", ErrorCode.INVALID_ARGUMENT, "'tool' must be a string")

        val argsEl = obj["arguments"]
            ?: return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Missing required object 'arguments'")
        val args = argsEl as? JsonObject
            ?: return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "'arguments' must be a JSON object")

        return validate(
            SceneCommand(
                commandId = commandId,
                batchId = batchId,
                source = source,
                tool = tool,
                arguments = args,
            ),
        )
    }

    fun validate(command: SceneCommand): ValidationResult {
        validateId(command.commandId, "commandId")?.let {
            return invalid(command.commandId, command.tool, ErrorCode.INVALID_ARGUMENT, it)
        }
        command.batchId?.let { batchId ->
            validateId(batchId, "batchId")?.let {
                return invalid(command.commandId, command.tool, ErrorCode.INVALID_ARGUMENT, it)
            }
        }

        val schema = ToolCatalog[command.tool]
            ?: return invalid(
                command.commandId,
                command.tool,
                ErrorCode.UNSUPPORTED_TOOL,
                "Unknown tool '${command.tool}'",
            )

        val args = command.arguments

        // Check unknown keys (additionalProperties: false)
        if (!schema.additionalProperties) {
            for (key in args.keys) {
                if (key !in schema.properties) {
                    return invalid(
                        command.commandId, command.tool, ErrorCode.INVALID_ARGUMENT,
                        "Unknown argument '$key' for tool '${command.tool}'",
                    )
                }
            }
        }

        // Check required keys
        for (req in schema.required) {
            if (!args.containsKey(req)) {
                val hint = if (command.tool == "reparent_object" && req == "parentId") {
                    " (pass null to unparent)"
                } else {
                    ""
                }
                return invalid(
                    command.commandId, command.tool, ErrorCode.INVALID_ARGUMENT,
                    "Missing required field '$req'$hint",
                )
            }
        }

        // Validate each argument against its schema
        for ((key, value) in args) {
            val propSchema = schema.properties[key] ?: continue

            // Special wire acceptance: set_keyframe.value allows bare number for scalar properties
            if (command.tool == "set_keyframe" && key == "value") {
                if (value is JsonPrimitive && !value.isString && value.booleanOrNull == null) {
                    val d = value.doubleOrNull
                    if (d == null || !d.isFinite()) {
                        return invalid(command.commandId, command.tool, ErrorCode.INVALID_ARGUMENT, "value must be finite")
                    }
                    continue
                }
            }

            // Special nullable error message for reparent_object.parentId
            if (command.tool == "reparent_object" && key == "parentId") {
                if (value is JsonNull) continue
                val s = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: return invalid(
                        command.commandId, command.tool, ErrorCode.INVALID_ARGUMENT,
                        "Field 'parentId' must be a string or null",
                    )
                if (s.trim().isEmpty()) {
                    return invalid(
                        command.commandId, command.tool, ErrorCode.INVALID_ARGUMENT,
                        "Use null to unparent, not empty string",
                    )
                }
            }

            validateValue(command.commandId, command.tool, key, value, propSchema)?.let { return it }
        }

        // Stage 2: semantic, polymorphic discriminator & cross-field rules
        return validateSemanticRules(command)
    }

    private fun validateValue(
        commandId: String,
        tool: String,
        path: String,
        value: JsonElement,
        schema: PropertySchema,
    ): ValidationResult.Invalid? {
        if (value is JsonNull) {
            return if (schema.nullable) {
                null
            } else {
                invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' cannot be null")
            }
        }

        return when (schema.type) {
            SchemaType.STRING -> {
                val prim = value as? JsonPrimitive
                if (prim == null || !prim.isString) {
                    return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' must be a string")
                }
                val s = prim.content
                val leafKey = path.substringAfterLast('.').substringBefore('[')
                if (leafKey in idFieldNames && schema.enumValues == null) {
                    validateId(s, path)?.let { return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, it) }
                } else if (leafKey in nonEmptyTrimmedNames && schema.minLength != null && schema.minLength > 0) {
                    if (s.trim().isEmpty()) {
                        return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' must not be empty or blank")
                    }
                    if (hasControlChars(s)) {
                        return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' contains control characters")
                    }
                }
                if (schema.minLength != null && s.length < schema.minLength) {
                    return invalid(
                        commandId, tool, ErrorCode.INVALID_ARGUMENT,
                        "Field '$path' length ${s.length} < minLength ${schema.minLength}",
                    )
                }
                if (schema.maxLength != null && s.length > schema.maxLength) {
                    return invalid(
                        commandId, tool, ErrorCode.INVALID_ARGUMENT,
                        "Field '$path' length ${s.length} > maxLength ${schema.maxLength}",
                    )
                }
                if (schema.enumValues != null && s !in schema.enumValues) {
                    return invalid(
                        commandId, tool, ErrorCode.INVALID_ARGUMENT,
                        "Invalid value '$s' for '$path'; allowed: ${schema.enumValues.joinToString(", ")}",
                    )
                }
                null
            }

            SchemaType.BOOLEAN -> {
                val prim = value as? JsonPrimitive
                val b = if (prim != null && !prim.isString) prim.booleanOrNull else null
                if (b == null) {
                    return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' must be a boolean")
                }
                null
            }

            SchemaType.NUMBER -> {
                val prim = value as? JsonPrimitive
                if (prim == null || prim.isString || prim.booleanOrNull != null) {
                    return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' must be a finite number")
                }
                val d = prim.doubleOrNull
                if (d == null || !d.isFinite()) {
                    return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' must be a finite number")
                }
                if (schema.minimum != null && d < schema.minimum) {
                    return invalid(
                        commandId, tool, ErrorCode.INVALID_ARGUMENT,
                        "Field '$path' value $d < minimum ${schema.minimum}",
                    )
                }
                if (schema.maximum != null && d > schema.maximum) {
                    return invalid(
                        commandId, tool, ErrorCode.INVALID_ARGUMENT,
                        "Field '$path' value $d > maximum ${schema.maximum}",
                    )
                }
                null
            }

            SchemaType.INTEGER -> {
                val prim = value as? JsonPrimitive
                if (prim == null || prim.isString || prim.booleanOrNull != null) {
                    return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' must be an integer")
                }
                val d = prim.doubleOrNull
                if (d == null || !d.isFinite()) {
                    return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' must be a finite integer")
                }
                if (prim.longOrNull == null || floor(d) != d) {
                    return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' must be an integer, got '$prim'")
                }
                val longVal = prim.longOrNull!!
                if (schema.minimum != null && longVal.toDouble() < schema.minimum) {
                    return invalid(
                        commandId, tool, ErrorCode.INVALID_ARGUMENT,
                        "Field '$path' value $longVal < minimum ${schema.minimum.toLong()}",
                    )
                }
                if (schema.maximum != null && longVal.toDouble() > schema.maximum) {
                    return invalid(
                        commandId, tool, ErrorCode.INVALID_ARGUMENT,
                        "Field '$path' value $longVal > maximum ${schema.maximum.toLong()}",
                    )
                }
                null
            }

            SchemaType.ARRAY -> {
                val arr = value as? JsonArray
                    ?: return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' must be an array")
                if (schema.minItems != null && arr.size < schema.minItems) {
                    return invalid(
                        commandId, tool, ErrorCode.INVALID_ARGUMENT,
                        "Field '$path' size ${arr.size} < minItems ${schema.minItems}",
                    )
                }
                if (schema.maxItems != null && arr.size > schema.maxItems) {
                    return invalid(
                        commandId, tool, ErrorCode.INVALID_ARGUMENT,
                        "Field '$path' size ${arr.size} > maxItems ${schema.maxItems}",
                    )
                }
                val itemSchema = schema.items
                if (itemSchema != null) {
                    arr.forEachIndexed { idx, el ->
                        validateValue(commandId, tool, "$path[$idx]", el, itemSchema)?.let { return it }
                    }
                }
                null
            }

            SchemaType.OBJECT -> {
                val obj = value as? JsonObject
                    ?: return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Field '$path' must be an object")
                val props = schema.properties.orEmpty()
                if (!schema.additionalProperties) {
                    for (k in obj.keys) {
                        if (k !in props) {
                            return invalid(
                                commandId, tool, ErrorCode.INVALID_ARGUMENT,
                                "Unknown field '$path.$k'",
                            )
                        }
                    }
                }
                for (req in schema.required) {
                    if (!obj.containsKey(req)) {
                        return invalid(
                            commandId, tool, ErrorCode.INVALID_ARGUMENT,
                            "Missing required field '$path.$req'",
                        )
                    }
                }
                for ((k, v) in obj) {
                    val ps = props[k] ?: continue
                    validateValue(commandId, tool, "$path.$k", v, ps)?.let { return it }
                }
                null
            }
        }
    }

    private fun validateSemanticRules(command: SceneCommand): ValidationResult {
        val args = command.arguments
        val id = command.commandId
        val tool = command.tool

        when (tool) {
            "add_primitive" -> {
                if (args.strOrNull("primitive") == "text_3d") {
                    val text = args.strOrNull("text")
                    if (text == null || text.trim().isEmpty()) {
                        return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "Parameter 'text' is required and non-empty for primitive 'text_3d'")
                    }
                }
            }

            "set_transform" -> {
                if (!args.containsKey("location") && !args.containsKey("rotationDeg") && !args.containsKey("scale")) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "At least one of location, rotationDeg, or scale must be provided")
                }
            }

            "set_object_flags" -> {
                val anyField = listOf("name", "visible", "locked", "renderable", "wireframe").any { args.containsKey(it) }
                if (!anyField) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "At least one flag or name must be provided")
                }
            }

            "add_modifier" -> {
                val type = args.strOrNull("type") ?: ""
                val params = args["params"] as? JsonObject
                if (params != null) {
                    val allowed = PolymorphicParamSchemas.ModifierParamRules.allowedKeysByType[type].orEmpty()
                    for (k in params.keys) {
                        if (k !in allowed) {
                            return invalid(
                                id, tool, ErrorCode.INVALID_ARGUMENT,
                                "Parameter 'params.$k' is not valid for modifier type '$type'; allowed: ${allowed.sorted().joinToString(", ")}",
                            )
                        }
                    }
                    if (type == "wireframe") {
                        val thickness = params.doubleOrNull("thickness")
                        if (thickness != null && thickness < 0.001) {
                            return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "wireframe thickness must be >= 0.001")
                        }
                    }
                }
            }

            "update_modifier" -> {
                val action = args.strOrNull("action")
                if (action != "update" && args.containsKey("params")) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "'params' is only allowed when action == 'update'")
                }
                if (action == "update" &&
                    !args.containsKey("params") &&
                    !args.containsKey("viewportEnabled") &&
                    !args.containsKey("renderEnabled")
                ) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "action 'update' requires params, viewportEnabled, or renderEnabled")
                }
            }

            "add_or_update_light" -> {
                val inner = args.doubleOrNull("innerConeDeg")
                val outer = args.doubleOrNull("outerConeDeg")
                if (inner != null && outer != null && inner >= outer) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "innerConeDeg ($inner) must be < outerConeDeg ($outer)")
                }
            }

            "add_or_update_camera" -> {
                val near = args.doubleOrNull("near")
                val far = args.doubleOrNull("far")
                if (near != null && far != null && far <= near) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "far ($far) must be > near ($near)")
                }
            }

            "create_armature" -> {
                val bones = args["bones"] as? JsonArray ?: return ValidationResult.Valid(command)
                val parentByBoneId = linkedMapOf<String, String?>()
                for (el in bones) {
                    val b = el as? JsonObject ?: continue
                    val boneId = b.strOrNull("id") ?: continue
                    if (parentByBoneId.containsKey(boneId)) {
                        return invalid(id, tool, ErrorCode.DUPLICATE_ID, "Duplicate bone id '$boneId'")
                    }
                    parentByBoneId[boneId] = b.strOrNull("parentBoneId")
                }
                for ((boneId, parentId) in parentByBoneId) {
                    if (parentId != null && !parentByBoneId.containsKey(parentId)) {
                        return invalid(id, tool, ErrorCode.NOT_FOUND, "Bone '$boneId' references missing parentBoneId '$parentId'")
                    }
                }
                // Cycle check across bone hierarchy
                for (boneId in parentByBoneId.keys) {
                    val visited = mutableSetOf<String>()
                    var cur: String? = boneId
                    while (cur != null) {
                        if (!visited.add(cur)) {
                            return invalid(id, tool, ErrorCode.PARENT_CYCLE, "Bone hierarchy cycle detected involving '$boneId'")
                        }
                        cur = parentByBoneId[cur]
                    }
                }
            }

            "add_constraint" -> {
                val type = args.strOrNull("type")
                if (type != "limit_transform" && !args.containsKey("targetId")) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "targetId is required for constraint type '$type'")
                }
                val minArr = args.doubleListOrNull("min")
                val maxArr = args.doubleListOrNull("max")
                if (minArr != null && maxArr != null && minArr.size == 3 && maxArr.size == 3) {
                    for (i in 0 until 3) {
                        if (minArr[i] > maxArr[i]) {
                            return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "min[$i] (${minArr[i]}) must be <= max[$i] (${maxArr[i]})")
                        }
                    }
                }
            }

            "set_timeline" -> {
                val start = args.doubleOrNull("startFrame")
                val end = args.doubleOrNull("endFrame")
                if (start != null && end != null && end <= start) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "endFrame ($end) must be > startFrame ($start)")
                }
            }

            "set_keyframe" -> {
                val prop = args.strOrNull("property") ?: ""
                val valEl = args["value"] ?: return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "Missing required field 'value'")
                validateKeyframePropertyAndValue(id, tool, prop, valEl)?.let { return it }
            }

            "delete_keyframes" -> {
                args.strOrNull("property")?.let { prop ->
                    if (!isAllowedKeyframeProperty(prop)) {
                        return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "Disallowed keyframe property '$prop'")
                    }
                }
                val fs = args.doubleOrNull("frameStart")
                val fe = args.doubleOrNull("frameEnd")
                if (fs != null && fe != null && fe < fs) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "frameEnd ($fe) must be >= frameStart ($fs)")
                }
            }

            "configure_physics" -> {
                val kind = args.strOrNull("kind") ?: ""
                val config = args["config"] as? JsonObject
                if (config != null) {
                    val allowed = PolymorphicParamSchemas.PhysicsConfigRules.allowedKeysByKind[kind].orEmpty()
                    for (k in config.keys) {
                        if (k !in allowed) {
                            return invalid(
                                id, tool, ErrorCode.INVALID_ARGUMENT,
                                "Parameter 'config.$k' is not valid for physics kind '$kind'; allowed: ${allowed.sorted().joinToString(", ")}",
                            )
                        }
                    }
                }
            }

            "bake_physics" -> {
                val start = args.doubleOrNull("startFrame")
                val end = args.doubleOrNull("endFrame")
                if (start != null && end != null && end <= start) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "endFrame ($end) must be > startFrame ($start)")
                }
            }

            "render_scene" -> {
                val start = args.doubleOrNull("startFrame")
                val end = args.doubleOrNull("endFrame")
                if (start != null && end != null && end < start) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "endFrame ($end) must be >= startFrame ($start)")
                }
            }

            "save_or_export" -> {
                args.strOrNull("filename")?.let { filename ->
                    validateSafeFilename(filename)?.let {
                        return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, it)
                    }
                }
            }

            "undo_last" -> {
                if (args.containsKey("steps") && args.containsKey("batchId")) {
                    return invalid(id, tool, ErrorCode.INVALID_ARGUMENT, "Specify either 'steps' or 'batchId', not both")
                }
            }
        }

        return ValidationResult.Valid(command)
    }

    private fun isAllowedKeyframeProperty(prop: String): Boolean =
        prop in scalarFixedProperties ||
            prop in vec3FixedProperties ||
            prop in rgbaFixedProperties ||
            shapeKeyPropertyRegex.matches(prop) ||
            modifierPropertyRegex.matches(prop) ||
            boneRotationPropertyRegex.matches(prop)

    private fun validateKeyframePropertyAndValue(
        commandId: String,
        tool: String,
        prop: String,
        valueEl: JsonElement,
    ): ValidationResult.Invalid? {
        // Scalar properties: accept bare number OR [v]
        val scalarBounds: Pair<Double, Double>? = when {
            prop in scalarFixedProperties -> scalarFixedProperties.getValue(prop)
            shapeKeyPropertyRegex.matches(prop) -> 0.0 to 1.0
            modifierPropertyRegex.matches(prop) -> Double.NEGATIVE_INFINITY to Double.POSITIVE_INFINITY
            else -> null
        }
        if (scalarBounds != null) {
            val scalar: Double = when (valueEl) {
                is JsonPrimitive -> {
                    if (valueEl.isString || valueEl.booleanOrNull != null) {
                        return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Scalar keyframe '$prop' value must be a finite number or [v]")
                    }
                    valueEl.doubleOrNull ?: return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Scalar keyframe '$prop' value must be finite")
                }
                is JsonArray -> {
                    if (valueEl.size != 1) {
                        return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Scalar keyframe '$prop' expects 1 value [v], got ${valueEl.size}")
                    }
                    val p = valueEl[0] as? JsonPrimitive
                    if (p == null || p.isString || p.booleanOrNull != null) {
                        return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Scalar keyframe '$prop' value must be finite")
                    }
                    p.doubleOrNull ?: return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Scalar keyframe '$prop' value must be finite")
                }
                else -> return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Scalar keyframe '$prop' value must be a number or [v]")
            }
            if (!scalar.isFinite()) {
                return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Scalar keyframe '$prop' value must be finite")
            }
            if (scalarBounds.first.isFinite() && scalar < scalarBounds.first) {
                return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Keyframe '$prop' value $scalar < minimum ${scalarBounds.first}")
            }
            if (scalarBounds.second.isFinite() && scalar > scalarBounds.second) {
                return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Keyframe '$prop' value $scalar > maximum ${scalarBounds.second}")
            }
            return null
        }

        // Vec3 properties
        if (prop in vec3FixedProperties || boneRotationPropertyRegex.matches(prop)) {
            val arr = valueEl as? JsonArray
                ?: return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Vec3 keyframe '$prop' expects array [x, y, z]")
            if (arr.size != 3) {
                return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Vec3 keyframe '$prop' expects 3 numbers, got ${arr.size}")
            }
            for (i in 0 until 3) {
                val p = arr[i] as? JsonPrimitive
                val d = if (p != null && !p.isString && p.booleanOrNull == null) p.doubleOrNull else null
                if (d == null || !d.isFinite()) {
                    return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Vec3 keyframe '$prop'[$i] must be a finite number")
                }
            }
            return null
        }

        // RGBA color property
        if (prop in rgbaFixedProperties) {
            val arr = valueEl as? JsonArray
                ?: return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "RGBA keyframe '$prop' expects array [r, g, b, a]")
            if (arr.size != 4) {
                return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "RGBA keyframe '$prop' expects 4 numbers, got ${arr.size}")
            }
            for (i in 0 until 4) {
                val p = arr[i] as? JsonPrimitive
                val d = if (p != null && !p.isString && p.booleanOrNull == null) p.doubleOrNull else null
                if (d == null || !d.isFinite() || d < 0.0 || d > 1.0) {
                    return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "RGBA keyframe '$prop'[$i] must be in [0, 1]")
                }
            }
            return null
        }

        return invalid(commandId, tool, ErrorCode.INVALID_ARGUMENT, "Disallowed keyframe property '$prop'")
    }

    fun validateSafeFilename(filename: String): String? {
        if (filename.isEmpty() || filename.length > 128) {
            return "Invalid filename length (${filename.length}); expected 1..128"
        }
        if (hasControlChars(filename)) {
            return "Filename contains control characters"
        }
        val lower = filename.lowercase()
        if (lower.contains("..") ||
            lower.contains("%2e") ||
            lower.contains("%2f") ||
            lower.contains("%5c") ||
            filename.contains('/') ||
            filename.contains('\\') ||
            filename.contains(':')
        ) {
            return "Filename '$filename' rejected by path traversal guard"
        }
        if (!safeFilenameRegex.matches(filename)) {
            return "Filename '$filename' must match ${safeFilenameRegex.pattern}"
        }
        return null
    }

    fun validateId(value: String, fieldName: String): String? {
        if (hasControlChars(value)) {
            return "Field '$fieldName' contains control characters"
        }
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            return "Field '$fieldName' must not be empty"
        }
        if (value.length > 64) {
            return "Field '$fieldName' length ${value.length} exceeds max 64"
        }
        if (trimmed.length != value.length) {
            return "Field '$fieldName' must not have leading or trailing whitespace"
        }
        return null
    }

    private fun exceedsMaxJsonDepth(rawJson: String, maxDepth: Int = MAX_JSON_NESTING_DEPTH): Boolean {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in 0 until rawJson.length) {
            val c = rawJson[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{', '[' -> {
                    depth++
                    if (depth > maxDepth) return true
                }
                '}', ']' -> {
                    if (depth > 0) depth--
                }
            }
        }
        return false
    }

    private fun hasControlChars(s: String): Boolean = s.any { it.code in 0..0x1F || it.code == 0x7F }

    private fun invalid(commandId: String, tool: String, code: ErrorCode, message: String) =
        ValidationResult.Invalid(commandId, tool, code, message)

    private fun JsonObject.strOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.doubleOrNull(key: String): Double? {
        val p = this[key] as? JsonPrimitive ?: return null
        if (p.isString || p.booleanOrNull != null) return null
        return p.doubleOrNull
    }

    private fun JsonObject.doubleListOrNull(key: String): List<Double>? {
        val arr = this[key] as? JsonArray ?: return null
        return arr.map { el ->
            val p = el as? JsonPrimitive ?: return null
            if (p.isString || p.booleanOrNull != null) return null
            p.doubleOrNull ?: return null
        }
    }
}
