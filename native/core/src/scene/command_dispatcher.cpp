#include "animpro/scene/command_dispatcher.hpp"
#include "animpro/scene/naming.hpp"

#include <cstdint>
#include <filesystem>
#include <limits>
#include <unordered_map>
#include <unordered_set>

namespace animpro::scene {

static bool checkUnknownKeys(
    const nlohmann::json& obj,
    const std::unordered_set<std::string>& allowed,
    std::string& badKeyOut) {
    for (const auto& [k, _] : obj.items()) {
        if (allowed.find(k) == allowed.end()) {
            badKeyOut = k;
            return false;
        }
    }
    return true;
}

static bool parseFiniteVec3(const nlohmann::json& j, math::Vec3& out) {
    if (!j.is_array() || j.size() != 3) return false;
    for (std::size_t i = 0; i < 3; ++i) {
        if (!j[i].is_number()) return false;
    }
    math::Vec3 v{j[0].get<float>(), j[1].get<float>(), j[2].get<float>()};
    if (!v.isFinite()) return false;
    out = v;
    return true;
}

static const std::unordered_map<std::string, const char*>& deferredTools() {
    static const std::unordered_map<std::string, const char*> kMap{
        {"get_viewport_snapshot",     "M4"},
        {"add_primitive",             "M2"},
        {"add_curve",                 "M2"},
        {"edit_mesh_op",              "M2"},
        {"add_modifier",              "M2"},
        {"update_modifier",           "M2"},
        {"create_or_update_material", "M3"},
        {"assign_material",           "M3"},
        {"unwrap_uv",                 "M2"},
        {"add_or_update_light",       "M3"},
        {"set_world",                 "M3"},
        {"add_or_update_camera",      "M3"},
        {"create_armature",           "M3"},
        {"add_constraint",            "M3"},
        {"set_timeline",              "M3"},
        {"set_keyframe",              "M3"},
        {"delete_keyframes",          "M3"},
        {"configure_physics",         "M3"},
        {"bake_physics",              "M3"},
        {"load_template",             "M5"},
        {"render_scene",              "M4"},
        {"undo_last",                 "Kotlin SceneCommandBus HistoryStack"}
    };
    return kMap;
}

static CommandResult dispatchValidated(
    Scene& scene,
    const std::string& commandId,
    const std::string& tool,
    const nlohmann::json& args) {
    // Check deferred tools first (22 tools -> honest UNSUPPORTED_TOOL)
    const auto& deferred = deferredTools();
    if (auto it = deferred.find(tool); it != deferred.end()) {
        if (tool == "undo_last") {
            return CommandResult::failure(
                commandId, tool, ErrorCode::UNSUPPORTED_TOOL,
                "Tool 'undo_last' handled by Kotlin SceneCommandBus HistoryStack");
        }
        return CommandResult::failure(
            commandId, tool, ErrorCode::UNSUPPORTED_TOOL,
            std::string("Tool '") + tool + "' scheduled for milestone " + it->second);
    }

    std::string badKey;
    std::string err;

    if (tool == "get_scene_summary") {
        static const std::unordered_set<std::string> kAllowed{"includeKeyframes", "includeMaterials", "maxObjects"};
        if (!checkUnknownKeys(args, kAllowed, badKey)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Unknown argument: " + badKey);
        }
        bool incKeys = false;
        bool incMats = false;
        int maxObjs = 200;
        if (args.contains("includeKeyframes")) {
            if (!args["includeKeyframes"].is_boolean()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "includeKeyframes must be a boolean");
            }
            incKeys = args["includeKeyframes"].get<bool>();
        }
        if (args.contains("includeMaterials")) {
            if (!args["includeMaterials"].is_boolean()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "includeMaterials must be a boolean");
            }
            incMats = args["includeMaterials"].get<bool>();
        }
        if (args.contains("maxObjects")) {
            const auto& val = args["maxObjects"];
            if (!val.is_number_integer()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "maxObjects must be an integer");
            }
            std::int64_t requested = 0;
            if (val.is_number_unsigned()) {
                const auto u = val.get<std::uint64_t>();
                if (u > static_cast<std::uint64_t>(std::numeric_limits<std::int64_t>::max())) {
                    return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "maxObjects must be in 1..200");
                }
                requested = static_cast<std::int64_t>(u);
            } else {
                requested = val.get<std::int64_t>();
            }
            if (requested < 1 || requested > 200) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "maxObjects must be in 1..200");
            }
            maxObjs = static_cast<int>(requested);
        }
        return CommandResult::success(
            commandId, tool, "Scene summary returned",
            scene.buildSummaryJson(maxObjs, incKeys, incMats));
    }

    if (tool == "get_object_details") {
        static const std::unordered_set<std::string> kAllowed{"objectId"};
        if (!checkUnknownKeys(args, kAllowed, badKey)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Unknown argument: " + badKey);
        }
        if (!args.contains("objectId") || !args["objectId"].is_string()) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Missing required string 'objectId'");
        }
        const std::string objId = args["objectId"].get<std::string>();
        if (!validateId(objId, &err)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, err);
        }
        nlohmann::json details = scene.buildObjectDetailsJson(objId);
        if (details.is_null()) {
            return CommandResult::failure(commandId, tool, ErrorCode::NOT_FOUND, "Object '" + objId + "' not found");
        }
        return CommandResult::success(commandId, tool, "Object details returned", std::move(details));
    }

    if (tool == "clear_scene") {
        static const std::unordered_set<std::string> kAllowed{"keepDefaults"};
        if (!checkUnknownKeys(args, kAllowed, badKey)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Unknown argument: " + badKey);
        }
        bool keepDefaults = true;
        if (args.contains("keepDefaults")) {
            if (!args["keepDefaults"].is_boolean()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "keepDefaults must be a boolean");
            }
            keepDefaults = args["keepDefaults"].get<bool>();
        }
        scene.clear(keepDefaults);
        return CommandResult::success(
            commandId, tool, "Scene cleared",
            nlohmann::json{{"keepDefaults", keepDefaults}, {"objectCount", scene.nodes().size()}});
    }

    if (tool == "create_collection") {
        static const std::unordered_set<std::string> kAllowed{"name", "parentCollectionId"};
        if (!checkUnknownKeys(args, kAllowed, badKey)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Unknown argument: " + badKey);
        }
        if (!args.contains("name") || !args["name"].is_string()) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Missing required string 'name'");
        }
        std::optional<std::string> parentColId;
        if (args.contains("parentCollectionId")) {
            if (!args["parentCollectionId"].is_string()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "parentCollectionId must be a string");
            }
            parentColId = args["parentCollectionId"].get<std::string>();
        }
        return scene.createCollection(args["name"].get<std::string>(), parentColId, std::nullopt, commandId);
    }

    if (tool == "duplicate_object") {
        static const std::unordered_set<std::string> kAllowed{"objectId", "linkedMesh", "location", "name"};
        if (!checkUnknownKeys(args, kAllowed, badKey)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Unknown argument: " + badKey);
        }
        if (!args.contains("objectId") || !args["objectId"].is_string()) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Missing required string 'objectId'");
        }
        const std::string objId = args["objectId"].get<std::string>();
        if (!validateId(objId, &err)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, err);
        }
        DuplicateOptions opts{};
        if (args.contains("linkedMesh")) {
            if (!args["linkedMesh"].is_boolean()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "linkedMesh must be a boolean");
            }
            opts.linkedMesh = args["linkedMesh"].get<bool>();
        }
        if (args.contains("location")) {
            math::Vec3 loc{};
            if (!parseFiniteVec3(args["location"], loc)) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "location must be a finite [x, y, z] array");
            }
            opts.location = loc;
        }
        if (args.contains("name")) {
            if (!args["name"].is_string()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "name must be a string");
            }
            opts.name = args["name"].get<std::string>();
        }
        return scene.duplicateObject(objId, opts, commandId);
    }

    if (tool == "delete_object") {
        static const std::unordered_set<std::string> kAllowed{"objectId", "deleteChildren"};
        if (!checkUnknownKeys(args, kAllowed, badKey)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Unknown argument: " + badKey);
        }
        if (!args.contains("objectId") || !args["objectId"].is_string()) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Missing required string 'objectId'");
        }
        const std::string objId = args["objectId"].get<std::string>();
        if (!validateId(objId, &err)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, err);
        }
        bool deleteChildren = false;
        if (args.contains("deleteChildren")) {
            if (!args["deleteChildren"].is_boolean()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "deleteChildren must be a boolean");
            }
            deleteChildren = args["deleteChildren"].get<bool>();
        }
        return scene.deleteObject(objId, deleteChildren, commandId);
    }

    if (tool == "reparent_object") {
        static const std::unordered_set<std::string> kAllowed{"objectId", "parentId", "keepWorldTransform"};
        if (!checkUnknownKeys(args, kAllowed, badKey)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Unknown argument: " + badKey);
        }
        if (!args.contains("objectId") || !args["objectId"].is_string()) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Missing required string 'objectId'");
        }
        if (!args.contains("parentId")) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Missing required field 'parentId' (pass null to unparent)");
        }
        const std::string objId = args["objectId"].get<std::string>();
        if (!validateId(objId, &err)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, err);
        }
        std::optional<std::string> parentId;
        if (args["parentId"].is_null()) {
            parentId = std::nullopt;
        } else if (args["parentId"].is_string()) {
            const std::string pid = args["parentId"].get<std::string>();
            if (pid.empty()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Use null to unparent, not empty string");
            }
            if (!validateId(pid, &err)) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, err);
            }
            parentId = pid;
        } else {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "parentId must be a string or null");
        }
        bool keepWorld = true;
        if (args.contains("keepWorldTransform")) {
            if (!args["keepWorldTransform"].is_boolean()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "keepWorldTransform must be a boolean");
            }
            keepWorld = args["keepWorldTransform"].get<bool>();
        }
        return scene.reparentObject(objId, parentId, keepWorld, commandId);
    }

    if (tool == "set_transform") {
        static const std::unordered_set<std::string> kAllowed{"objectId", "location", "rotationDeg", "scale"};
        if (!checkUnknownKeys(args, kAllowed, badKey)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Unknown argument: " + badKey);
        }
        if (!args.contains("objectId") || !args["objectId"].is_string()) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Missing required string 'objectId'");
        }
        const std::string objId = args["objectId"].get<std::string>();
        if (!validateId(objId, &err)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, err);
        }
        TransformUpdate upd{};
        if (args.contains("location")) {
            math::Vec3 v{};
            if (!parseFiniteVec3(args["location"], v)) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "location must be a finite [x, y, z] array");
            }
            upd.location = v;
        }
        if (args.contains("rotationDeg")) {
            math::Vec3 v{};
            if (!parseFiniteVec3(args["rotationDeg"], v)) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "rotationDeg must be a finite [x, y, z] array");
            }
            upd.rotationDeg = v;
        }
        if (args.contains("scale")) {
            math::Vec3 v{};
            if (!parseFiniteVec3(args["scale"], v)) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "scale must be a finite [x, y, z] array");
            }
            upd.scale = v;
        }
        return scene.setTransform(objId, upd, commandId);
    }

    if (tool == "set_object_flags") {
        static const std::unordered_set<std::string> kAllowed{"objectId", "name", "visible", "locked", "renderable", "wireframe"};
        if (!checkUnknownKeys(args, kAllowed, badKey)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Unknown argument: " + badKey);
        }
        if (!args.contains("objectId") || !args["objectId"].is_string()) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Missing required string 'objectId'");
        }
        const std::string objId = args["objectId"].get<std::string>();
        if (!validateId(objId, &err)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, err);
        }
        FlagsUpdate upd{};
        if (args.contains("name")) {
            if (!args["name"].is_string()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "name must be a string");
            }
            upd.name = args["name"].get<std::string>();
        }
        if (args.contains("visible")) {
            if (!args["visible"].is_boolean()) return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "visible must be a boolean");
            upd.visible = args["visible"].get<bool>();
        }
        if (args.contains("locked")) {
            if (!args["locked"].is_boolean()) return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "locked must be a boolean");
            upd.locked = args["locked"].get<bool>();
        }
        if (args.contains("renderable")) {
            if (!args["renderable"].is_boolean()) return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "renderable must be a boolean");
            upd.renderable = args["renderable"].get<bool>();
        }
        if (args.contains("wireframe")) {
            if (!args["wireframe"].is_boolean()) return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "wireframe must be a boolean");
            upd.wireframe = args["wireframe"].get<bool>();
        }
        return scene.setObjectFlags(objId, upd, commandId);
    }

    if (tool == "save_or_export") {
        static const std::unordered_set<std::string> kAllowed{"format", "filename", "convertYUpToZUp"};
        if (!checkUnknownKeys(args, kAllowed, badKey)) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Unknown argument: " + badKey);
        }
        if (args.contains("convertYUpToZUp") && !args["convertYUpToZUp"].is_boolean()) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "convertYUpToZUp must be a boolean");
        }
        if (!args.contains("format") || !args["format"].is_string()) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Missing required string 'format'");
        }
        const std::string fmt = args["format"].get<std::string>();
        if (fmt == "glb" || fmt == "gltf" || fmt == "obj" || fmt == "stl") {
            return CommandResult::failure(
                commandId, tool, ErrorCode::UNSUPPORTED_TOOL,
                "Export format '" + fmt + "' scheduled for milestone M2");
        }
        if (fmt != "apro") {
            return CommandResult::failure(
                commandId, tool, ErrorCode::INVALID_ARGUMENT,
                "Invalid format '" + fmt + "'; allowed: apro, glb, gltf, obj, stl");
        }
        std::string filename = "scene.apro";
        if (args.contains("filename")) {
            if (!args["filename"].is_string()) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "filename must be a string");
            }
            filename = args["filename"].get<std::string>();
            if (!sanitizeExportFilename(filename, &err)) {
                return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, err);
            }
        }
        const std::filesystem::path outPath = std::filesystem::path(scene.exportDir()) / filename;
        return scene.saveAproAtomic(outPath.string(), {}, commandId);
    }

    return CommandResult::failure(
        commandId, tool, ErrorCode::UNSUPPORTED_TOOL,
        "Unknown tool '" + tool + "'");
}

CommandResult executeCommandJson(Scene& scene, const std::string& commandJson) {
    try {
        if (commandJson.find('\0') != std::string::npos) {
            return CommandResult::failure("", "", ErrorCode::INVALID_ARGUMENT, "Command JSON contains embedded NUL byte");
        }
        const nlohmann::json env = nlohmann::json::parse(commandJson.begin(), commandJson.end(), nullptr, /*allow_exceptions=*/false);
        if (env.is_discarded() || !env.is_object()) {
            return CommandResult::failure("", "", ErrorCode::INVALID_ARGUMENT, "Malformed JSON command envelope");
        }

        static const std::unordered_set<std::string> kEnvelopeKeys{
            "commandId", "batchId", "source", "tool", "arguments"
        };
        std::string badKey;
        if (!checkUnknownKeys(env, kEnvelopeKeys, badKey)) {
            return CommandResult::failure("", "", ErrorCode::INVALID_ARGUMENT, "Unknown envelope field: " + badKey);
        }

        if (!env.contains("commandId") || !env["commandId"].is_string()) {
            return CommandResult::failure("", "", ErrorCode::INVALID_ARGUMENT, "Missing required string 'commandId'");
        }
        const std::string commandId = env["commandId"].get<std::string>();
        std::string err;
        if (!validateId(commandId, &err)) {
            return CommandResult::failure(commandId, "", ErrorCode::INVALID_ARGUMENT, "Invalid commandId: " + err);
        }

        if (env.contains("batchId") && !env["batchId"].is_null()) {
            if (!env["batchId"].is_string() || !validateId(env["batchId"].get<std::string>(), &err)) {
                return CommandResult::failure(commandId, "", ErrorCode::INVALID_ARGUMENT, "Invalid batchId");
            }
        }

        if (env.contains("source")) {
            if (!env["source"].is_string()) {
                return CommandResult::failure(commandId, "", ErrorCode::INVALID_ARGUMENT, "source must be a string");
            }
            const std::string src = env["source"].get<std::string>();
            if (src != "manual" && src != "ai_agent" && src != "template" && src != "undo_redo") {
                return CommandResult::failure(
                    commandId, "", ErrorCode::INVALID_ARGUMENT,
                    "Invalid source '" + src + "'; allowed: manual, ai_agent, template, undo_redo");
            }
        }

        if (!env.contains("tool") || !env["tool"].is_string()) {
            return CommandResult::failure(commandId, "", ErrorCode::INVALID_ARGUMENT, "Missing required string 'tool'");
        }
        const std::string tool = env["tool"].get<std::string>();

        if (!env.contains("arguments") || !env["arguments"].is_object()) {
            return CommandResult::failure(commandId, tool, ErrorCode::INVALID_ARGUMENT, "Missing required object 'arguments'");
        }

        return dispatchValidated(scene, commandId, tool, env["arguments"]);
    } catch (const std::bad_alloc&) {
        return CommandResult::failure("", "", ErrorCode::OUT_OF_MEMORY, "Out of memory executing command");
    } catch (...) {
        return CommandResult::failure("", "", ErrorCode::INVALID_ARGUMENT, "Unexpected error executing command");
    }
}

std::string buildSnapshotJson(
    const Scene& scene,
    int maxObjects,
    bool includeKeyframes,
    bool includeMaterials) {
    return scene.buildSummaryJson(maxObjects, includeKeyframes, includeMaterials).dump();
}

} // namespace animpro::scene
