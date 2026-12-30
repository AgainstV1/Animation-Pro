package com.animationpro.core.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Cross-provider JSON Schema primitive types (no `$ref`, `oneOf`, `anyOf`, `allOf`).
 */
enum class SchemaType(val jsonName: String, val geminiName: String) {
    OBJECT("object", "OBJECT"),
    STRING("string", "STRING"),
    NUMBER("number", "NUMBER"),
    INTEGER("integer", "INTEGER"),
    BOOLEAN("boolean", "BOOLEAN"),
    ARRAY("array", "ARRAY"),
}

/**
 * Provider wire format dialect for exporting tool parameter schemas.
 */
enum class SchemaDialect {
    OPENAI_COMPAT,
    ANTHROPIC,
    GEMINI_NATIVE,
}

/**
 * History / side-effect classification for a [ToolSchema].
 */
enum class ToolKind {
    READ_ONLY,
    MUTATING,
    NON_MUTATING_IO,
    NON_MUTATING_RENDER,
    HISTORY_CONTROL,
}

/**
 * Strict JSON Schema subset node for a single tool parameter or nested property.
 */
data class PropertySchema(
    val type: SchemaType,
    val description: String = "",
    val nullable: Boolean = false,
    val enumValues: List<String>? = null,
    val minimum: Double? = null,
    val maximum: Double? = null,
    val minLength: Int? = null,
    val maxLength: Int? = null,
    val minItems: Int? = null,
    val maxItems: Int? = null,
    val items: PropertySchema? = null,
    val properties: Map<String, PropertySchema>? = null,
    val required: List<String> = emptyList(),
    val additionalProperties: Boolean = false,
) {
    fun toJsonObject(dialect: SchemaDialect): JsonObject = buildJsonObject {
        when (dialect) {
            SchemaDialect.GEMINI_NATIVE -> {
                put("type", type.geminiName)
                if (nullable) {
                    put("nullable", true)
                }
            }
            SchemaDialect.OPENAI_COMPAT,
            SchemaDialect.ANTHROPIC,
            -> {
                if (nullable) {
                    put(
                        "type",
                        buildJsonArray {
                            add(JsonPrimitive(type.jsonName))
                            add(JsonPrimitive("null"))
                        },
                    )
                } else {
                    put("type", type.jsonName)
                }
            }
        }

        if (description.isNotEmpty()) {
            put("description", description)
        }
        if (enumValues != null) {
            put("enum", JsonArray(enumValues.map(::JsonPrimitive)))
        }
        if (minimum != null) {
            put("minimum", minimum)
        }
        if (maximum != null) {
            put("maximum", maximum)
        }
        if (minItems != null) {
            put("minItems", minItems)
        }
        if (maxItems != null) {
            put("maxItems", maxItems)
        }
        if (items != null) {
            put("items", items.toJsonObject(dialect))
        }
        if (type == SchemaType.OBJECT) {
            put(
                "properties",
                buildJsonObject {
                    properties.orEmpty().forEach { (k, v) ->
                        put(k, v.toJsonObject(dialect))
                    }
                },
            )
            if (required.isNotEmpty()) {
                put("required", JsonArray(required.map(::JsonPrimitive)))
            }
            if (dialect != SchemaDialect.GEMINI_NATIVE) {
                put("additionalProperties", additionalProperties)
            }
        }
    }

    companion object {
        fun str(
            description: String = "",
            nullable: Boolean = false,
            minLength: Int? = null,
            maxLength: Int? = null,
            enumValues: List<String>? = null,
        ) = PropertySchema(
            type = SchemaType.STRING,
            description = description,
            nullable = nullable,
            minLength = minLength,
            maxLength = maxLength,
            enumValues = enumValues,
        )

        fun id(description: String = "Identifier (1..64 chars).", nullable: Boolean = false) =
            str(description = description, nullable = nullable, minLength = 1, maxLength = 64)

        fun bool(description: String = "") = PropertySchema(
            type = SchemaType.BOOLEAN,
            description = description,
        )

        fun num(
            description: String = "",
            minimum: Double? = null,
            maximum: Double? = null,
        ) = PropertySchema(
            type = SchemaType.NUMBER,
            description = description,
            minimum = minimum,
            maximum = maximum,
        )

        fun int(
            description: String = "",
            minimum: Int? = null,
            maximum: Int? = null,
        ) = PropertySchema(
            type = SchemaType.INTEGER,
            description = description,
            minimum = minimum?.toDouble(),
            maximum = maximum?.toDouble(),
        )

        fun vec(
            size: Int,
            description: String = "",
            minimum: Double? = null,
            maximum: Double? = null,
        ) = PropertySchema(
            type = SchemaType.ARRAY,
            description = description,
            minItems = size,
            maxItems = size,
            items = num(minimum = minimum, maximum = maximum),
        )

        fun boolVec(size: Int, description: String = "") = PropertySchema(
            type = SchemaType.ARRAY,
            description = description,
            minItems = size,
            maxItems = size,
            items = bool(),
        )

        fun intArray(
            minItems: Int = 0,
            maxItems: Int,
            itemMin: Int? = null,
            itemMax: Int? = null,
            description: String = "",
        ) = PropertySchema(
            type = SchemaType.ARRAY,
            description = description,
            minItems = minItems,
            maxItems = maxItems,
            items = int(minimum = itemMin, maximum = itemMax),
        )

        fun obj(
            properties: Map<String, PropertySchema>,
            required: List<String> = emptyList(),
            description: String = "",
        ) = PropertySchema(
            type = SchemaType.OBJECT,
            description = description,
            properties = properties,
            required = required,
            additionalProperties = false,
        )
    }
}

/**
 * Full schema specification for a single declarative `SceneCommand` tool.
 */
data class ToolSchema(
    val name: String,
    val description: String,
    val kind: ToolKind,
    val isDestructive: Boolean = false,
    val properties: Map<String, PropertySchema> = emptyMap(),
    val required: List<String> = emptyList(),
    val additionalProperties: Boolean = false,
) {
    val isMutating: Boolean
        get() = kind == ToolKind.MUTATING

    fun toParametersJson(dialect: SchemaDialect): JsonObject = buildJsonObject {
        put(
            "type",
            if (dialect == SchemaDialect.GEMINI_NATIVE) SchemaType.OBJECT.geminiName else SchemaType.OBJECT.jsonName,
        )
        put(
            "properties",
            buildJsonObject {
                properties.forEach { (k, v) ->
                    put(k, v.toJsonObject(dialect))
                }
            },
        )
        if (required.isNotEmpty()) {
            put("required", JsonArray(required.map(::JsonPrimitive)))
        }
        if (dialect != SchemaDialect.GEMINI_NATIVE) {
            put("additionalProperties", additionalProperties)
        }
    }

    fun toToolDefinitionJson(dialect: SchemaDialect): JsonObject = when (dialect) {
        SchemaDialect.OPENAI_COMPAT -> buildJsonObject {
            put("type", "function")
            put(
                "function",
                buildJsonObject {
                    put("name", name)
                    put("description", description)
                    put("strict", false)
                    put("parameters", toParametersJson(dialect))
                },
            )
        }
        SchemaDialect.ANTHROPIC -> buildJsonObject {
            put("name", name)
            put("description", description)
            put("input_schema", toParametersJson(dialect))
        }
        SchemaDialect.GEMINI_NATIVE -> buildJsonObject {
            put("name", name)
            put("description", description)
            put("parameters", toParametersJson(dialect))
        }
    }
}
