#pragma once

#include "animpro/math/transform.hpp"

#include <nlohmann/json.hpp>

#include <optional>
#include <string>
#include <unordered_map>
#include <vector>

namespace animpro::scene {

enum class ObjectType {
    Mesh,
    Curve,
    Light,
    Camera,
    Armature,
    Empty,
    Particle
};

std::string objectTypeName(ObjectType type);
bool parseObjectType(const std::string& s, ObjectType& out);

/* Exact 15 ErrorCode entries from PROJECT.md Interface Contracts #1. */
enum class ErrorCode {
    OK,
    INVALID_ARGUMENT,
    NOT_FOUND,
    DUPLICATE_ID,
    PARENT_CYCLE,
    SHADER_CYCLE,
    CONSTRAINT_CYCLE,
    TOPOLOGY_MISMATCH,
    POLY_BUDGET_EXCEEDED,
    CSG_NON_MANIFOLD,
    UNSUPPORTED_TOOL,
    CANCELLED,
    OUT_OF_MEMORY,
    IO_ERROR,
    RENDER_ERROR
};

std::string errorCodeName(ErrorCode code);

struct NodeFlags {
    bool visible = true;
    bool locked = false;
    bool renderable = true;
    bool wireframe = false;

    bool operator==(const NodeFlags& o) const noexcept = default;
};

struct Collection {
    std::string id;
    std::string name;
    std::optional<std::string> parentCollectionId;
    NodeFlags flags{};
};

struct SceneNode {
    std::string id;
    std::string name;
    ObjectType type = ObjectType::Empty;
    std::string collectionId = "col_scene";
    std::optional<std::string> parentId;
    math::Transform localTransform{};
    NodeFlags flags{};
    std::optional<std::string> meshDataId;
    std::unordered_map<std::string, std::string> metadata;
};

struct CreateNodeDesc {
    std::optional<std::string> explicitId;
    std::string name;
    ObjectType type = ObjectType::Empty;
    std::string collectionId = "col_scene";
    std::optional<std::string> parentId;
    math::Transform localTransform{};
    NodeFlags flags{};
    std::optional<std::string> meshDataId;
    std::unordered_map<std::string, std::string> metadata;
};

struct CommandResult {
    std::string commandId;
    bool ok = false;
    std::string tool;
    ErrorCode code = ErrorCode::INVALID_ARGUMENT;
    std::string message;
    nlohmann::json data = nlohmann::json::object();
    std::vector<std::string> warnings;

    static CommandResult success(
        std::string cmdId,
        std::string toolName,
        std::string msg,
        nlohmann::json payload = nlohmann::json::object(),
        std::vector<std::string> warns = {}) {
        return CommandResult{
            std::move(cmdId), true, std::move(toolName), ErrorCode::OK,
            std::move(msg), std::move(payload), std::move(warns)
        };
    }

    static CommandResult failure(
        std::string cmdId,
        std::string toolName,
        ErrorCode errCode,
        std::string msg,
        nlohmann::json payload = nlohmann::json::object(),
        std::vector<std::string> warns = {}) {
        return CommandResult{
            std::move(cmdId), false, std::move(toolName), errCode,
            std::move(msg), std::move(payload), std::move(warns)
        };
    }

    nlohmann::json toJson() const;
};

} // namespace animpro::scene
