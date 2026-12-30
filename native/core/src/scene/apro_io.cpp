#include "animpro/scene/scene.hpp"
#include "animpro/scene/naming.hpp"

#include <cerrno>
#include <cstdint>
#include <cstring>
#include <fcntl.h>
#include <filesystem>
#include <fstream>
#include <limits>
#include <sys/stat.h>
#include <unistd.h>
#include <unordered_set>

namespace animpro::scene {

static constexpr std::size_t kMaxAproBytes = 64u * 1024u * 1024u;

static bool readVec3(const nlohmann::json& j, math::Vec3& out) {
    if (!j.is_array() || j.size() != 3) return false;
    for (std::size_t i = 0; i < 3; ++i) {
        if (!j[i].is_number()) return false;
    }
    math::Vec3 v{j[0].get<float>(), j[1].get<float>(), j[2].get<float>()};
    if (!v.isFinite()) return false;
    out = v;
    return true;
}

static bool readQuat(const nlohmann::json& j, math::Quat& out) {
    if (!j.is_array() || j.size() != 4) return false;
    for (std::size_t i = 0; i < 4; ++i) {
        if (!j[i].is_number()) return false;
    }
    math::Quat q{j[0].get<float>(), j[1].get<float>(), j[2].get<float>(), j[3].get<float>()};
    if (!q.isFinite()) return false;
    out = q.normalized();
    return true;
}

static bool readFlags(const nlohmann::json& j, NodeFlags& out) {
    if (!j.is_object()) return false;
    if (!j.contains("visible") || !j["visible"].is_boolean()) return false;
    if (!j.contains("locked") || !j["locked"].is_boolean()) return false;
    if (!j.contains("renderable") || !j["renderable"].is_boolean()) return false;
    if (!j.contains("wireframe") || !j["wireframe"].is_boolean()) return false;
    out.visible = j["visible"].get<bool>();
    out.locked = j["locked"].get<bool>();
    out.renderable = j["renderable"].get<bool>();
    out.wireframe = j["wireframe"].get<bool>();
    return true;
}

static bool isValidUtf8(const std::string& bytes) {
    std::size_t i = 0;
    const std::size_t n = bytes.size();
    while (i < n) {
        const unsigned char c = static_cast<unsigned char>(bytes[i]);
        if (c < 0x80) {
            ++i;
        } else if ((c & 0xE0) == 0xC0) {
            if (i + 1 >= n || (static_cast<unsigned char>(bytes[i + 1]) & 0xC0) != 0x80 || c < 0xC2) return false;
            i += 2;
        } else if ((c & 0xF0) == 0xE0) {
            if (i + 2 >= n) return false;
            const unsigned char c1 = static_cast<unsigned char>(bytes[i + 1]);
            const unsigned char c2 = static_cast<unsigned char>(bytes[i + 2]);
            if ((c1 & 0xC0) != 0x80 || (c2 & 0xC0) != 0x80) return false;
            if (c == 0xE0 && c1 < 0xA0) return false;
            if (c == 0xED && c1 >= 0xA0) return false;
            i += 3;
        } else if ((c & 0xF8) == 0xF0) {
            if (i + 3 >= n) return false;
            const unsigned char c1 = static_cast<unsigned char>(bytes[i + 1]);
            const unsigned char c2 = static_cast<unsigned char>(bytes[i + 2]);
            const unsigned char c3 = static_cast<unsigned char>(bytes[i + 3]);
            if ((c1 & 0xC0) != 0x80 || (c2 & 0xC0) != 0x80 || (c3 & 0xC0) != 0x80) return false;
            if (c == 0xF0 && c1 < 0x90) return false;
            if (c > 0xF4 || (c == 0xF4 && c1 >= 0x90)) return false;
            i += 4;
        } else {
            return false;
        }
    }
    return true;
}

static bool writeAll(int fd, const char* data, std::size_t size) {
    std::size_t written = 0;
    while (written < size) {
        const ssize_t rc = ::write(fd, data + written, size - written);
        if (rc < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        written += static_cast<std::size_t>(rc);
    }
    return true;
}

nlohmann::json Scene::toAproJson() const {
    nlohmann::json colArr = nlohmann::json::array();
    for (const auto& c : collections_) {
        colArr.push_back(nlohmann::json{
            {"id", c.id},
            {"name", c.name},
            {"parentCollectionId", c.parentCollectionId.has_value()
                ? nlohmann::json(*c.parentCollectionId)
                : nlohmann::json(nullptr)},
            {"flags", {
                {"visible", c.flags.visible},
                {"locked", c.flags.locked},
                {"renderable", c.flags.renderable},
                {"wireframe", c.flags.wireframe}
            }}
        });
    }

    nlohmann::json nodeArr = nlohmann::json::array();
    for (const auto& n : nodes_) {
        nodeArr.push_back(nlohmann::json{
            {"id", n.id},
            {"name", n.name},
            {"type", objectTypeName(n.type)},
            {"collectionId", n.collectionId},
            {"parentId", n.parentId.has_value() ? nlohmann::json(*n.parentId) : nlohmann::json(nullptr)},
            {"localTransform", {
                {"location", {n.localTransform.location.x, n.localTransform.location.y, n.localTransform.location.z}},
                {"rotation", {n.localTransform.rotation.x, n.localTransform.rotation.y, n.localTransform.rotation.z, n.localTransform.rotation.w}},
                {"scale", {n.localTransform.scale.x, n.localTransform.scale.y, n.localTransform.scale.z}}
            }},
            {"flags", {
                {"visible", n.flags.visible},
                {"locked", n.flags.locked},
                {"renderable", n.flags.renderable},
                {"wireframe", n.flags.wireframe}
            }},
            {"meshDataId", n.meshDataId.has_value() ? nlohmann::json(*n.meshDataId) : nlohmann::json(nullptr)},
            {"metadata", n.metadata}
        });
    }

    return nlohmann::json{
        {"format", "apro"},
        {"schemaVersion", 1},
        {"coordinateSystem", "+Y_up"},
        {"nextId", nextId_},
        {"nextMeshId", nextMeshId_},
        {"frame", currentFrame_},
        {"fps", fps_},
        {"startFrame", startFrame_},
        {"endFrame", endFrame_},
        {"activeCameraId", activeCameraId_.has_value() ? nlohmann::json(*activeCameraId_) : nlohmann::json(nullptr)},
        {"activeObjectId", activeObjectId_.has_value() ? nlohmann::json(*activeObjectId_) : nlohmann::json(nullptr)},
        {"selectedIds", selectedIds_},
        {"collections", std::move(colArr)},
        {"nodes", std::move(nodeArr)}
    };
}

CommandResult Scene::fromAproJson(const nlohmann::json& j, Scene& outScene, const std::string& commandId) {
    if (!j.is_object()) {
        return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Root .apro JSON must be an object");
    }
    if (!j.contains("format") || !j["format"].is_string() || j["format"].get<std::string>() != "apro") {
        return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Invalid .apro format header");
    }
    if (!j.contains("schemaVersion") || !j["schemaVersion"].is_number_integer() || j["schemaVersion"].get<int>() != 1) {
        return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Unsupported .apro schemaVersion (expected 1)");
    }
    if (!j.contains("coordinateSystem") || !j["coordinateSystem"].is_string() || j["coordinateSystem"].get<std::string>() != "+Y_up") {
        return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Unsupported .apro coordinateSystem (expected +Y_up)");
    }

    Scene loaded;
    loaded.collections_.clear();
    loaded.nodes_.clear();
    loaded.selectedIds_.clear();
    loaded.activeCameraId_.reset();
    loaded.activeObjectId_.reset();

    if (j.contains("frame")) {
        if (!j["frame"].is_number() || !math::isFinite(j["frame"].get<double>())) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Invalid frame value");
        }
        loaded.currentFrame_ = j["frame"].get<double>();
    }
    if (j.contains("fps")) {
        if (!j["fps"].is_number() || !math::isFinite(j["fps"].get<double>()) || j["fps"].get<double>() <= 0.0) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Invalid fps value");
        }
        loaded.fps_ = j["fps"].get<double>();
    }
    if (j.contains("startFrame")) {
        if (!j["startFrame"].is_number_integer()) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "startFrame must be an integer");
        }
        std::int64_t sf = 0;
        if (j["startFrame"].is_number_unsigned()) {
            const auto u = j["startFrame"].get<std::uint64_t>();
            if (u > static_cast<std::uint64_t>(std::numeric_limits<int>::max())) {
                return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "startFrame out of range");
            }
            sf = static_cast<std::int64_t>(u);
        } else {
            sf = j["startFrame"].get<std::int64_t>();
        }
        if (sf < 0 || sf > std::numeric_limits<int>::max()) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "startFrame must be >= 0");
        }
        loaded.startFrame_ = static_cast<int>(sf);
    }
    if (j.contains("endFrame")) {
        if (!j["endFrame"].is_number_integer()) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "endFrame must be an integer");
        }
        std::int64_t ef = 0;
        if (j["endFrame"].is_number_unsigned()) {
            const auto u = j["endFrame"].get<std::uint64_t>();
            if (u > static_cast<std::uint64_t>(std::numeric_limits<int>::max())) {
                return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "endFrame out of range");
            }
            ef = static_cast<std::int64_t>(u);
        } else {
            ef = j["endFrame"].get<std::int64_t>();
        }
        if (ef < 1 || ef > std::numeric_limits<int>::max()) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "endFrame must be >= 1");
        }
        loaded.endFrame_ = static_cast<int>(ef);
    }
    if (loaded.endFrame_ <= loaded.startFrame_) {
        return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "endFrame must be greater than startFrame");
    }
    if (j.contains("nextId")) {
        if (!j["nextId"].is_number_unsigned() || j["nextId"].get<uint64_t>() < 1) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "nextId must be a positive integer (>= 1)");
        }
        loaded.nextId_ = j["nextId"].get<uint64_t>();
    }
    if (j.contains("nextMeshId")) {
        if (!j["nextMeshId"].is_number_unsigned() || j["nextMeshId"].get<uint64_t>() < 1) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "nextMeshId must be a positive integer (>= 1)");
        }
        loaded.nextMeshId_ = j["nextMeshId"].get<uint64_t>();
    }

    // Parse collections
    if (!j.contains("collections") || !j["collections"].is_array() || j["collections"].empty()) {
        return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Missing or empty collections array");
    }
    std::unordered_set<std::string> colIds;
    for (const auto& cj : j["collections"]) {
        if (!cj.is_object() || !cj.contains("id") || !cj["id"].is_string() ||
            !cj.contains("name") || !cj["name"].is_string()) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Malformed collection entry");
        }
        Collection col{};
        col.id = cj["id"].get<std::string>();
        col.name = cj["name"].get<std::string>();
        std::string err;
        if (!validateId(col.id, &err) || !validateName(col.name, &err, 128)) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, err);
        }
        if (!colIds.insert(col.id).second) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::DUPLICATE_ID, "Duplicate collection ID: " + col.id);
        }
        if (cj.contains("parentCollectionId") && !cj["parentCollectionId"].is_null()) {
            if (!cj["parentCollectionId"].is_string()) {
                return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Invalid parentCollectionId");
            }
            col.parentCollectionId = cj["parentCollectionId"].get<std::string>();
        }
        if (cj.contains("flags")) {
            if (!readFlags(cj["flags"], col.flags)) {
                return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Malformed collection flags");
            }
        }
        loaded.collections_.push_back(std::move(col));
    }
    for (const auto& col : loaded.collections_) {
        if (col.parentCollectionId && colIds.count(*col.parentCollectionId) == 0) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::NOT_FOUND, "Missing parent collection: " + *col.parentCollectionId);
        }
        if (col.parentCollectionId && loaded.wouldCreateCollectionCycle(col.id, *col.parentCollectionId)) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::PARENT_CYCLE, "Collection cycle detected in .apro file");
        }
    }

    // Parse nodes
    if (!j.contains("nodes") || !j["nodes"].is_array()) {
        return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Missing nodes array");
    }
    std::unordered_set<std::string> nodeIds;
    for (const auto& nj : j["nodes"]) {
        if (!nj.is_object() ||
            !nj.contains("id") || !nj["id"].is_string() ||
            !nj.contains("name") || !nj["name"].is_string() ||
            !nj.contains("type") || !nj["type"].is_string() ||
            !nj.contains("collectionId") || !nj["collectionId"].is_string() ||
            !nj.contains("localTransform") || !nj["localTransform"].is_object()) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Malformed node entry");
        }
        SceneNode node{};
        node.id = nj["id"].get<std::string>();
        node.name = nj["name"].get<std::string>();
        std::string err;
        if (!validateId(node.id, &err) || !validateName(node.name, &err, 128)) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, err);
        }
        if (!nodeIds.insert(node.id).second) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::DUPLICATE_ID, "Duplicate node ID: " + node.id);
        }
        if (!parseObjectType(nj["type"].get<std::string>(), node.type)) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Unknown node type");
        }
        node.collectionId = nj["collectionId"].get<std::string>();
        if (colIds.count(node.collectionId) == 0) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::NOT_FOUND, "Node references missing collection: " + node.collectionId);
        }
        if (nj.contains("parentId") && !nj["parentId"].is_null()) {
            if (!nj["parentId"].is_string()) {
                return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Invalid parentId");
            }
            node.parentId = nj["parentId"].get<std::string>();
        }
        const auto& tf = nj["localTransform"];
        if (!tf.contains("location") || !readVec3(tf["location"], node.localTransform.location) ||
            !tf.contains("rotation") || !readQuat(tf["rotation"], node.localTransform.rotation) ||
            !tf.contains("scale") || !readVec3(tf["scale"], node.localTransform.scale)) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Malformed or non-finite localTransform");
        }
        if (nj.contains("flags")) {
            if (!readFlags(nj["flags"], node.flags)) {
                return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Malformed node flags");
            }
        }
        if (nj.contains("meshDataId") && !nj["meshDataId"].is_null()) {
            if (!nj["meshDataId"].is_string()) {
                return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Invalid meshDataId");
            }
            node.meshDataId = nj["meshDataId"].get<std::string>();
        }
        if (nj.contains("metadata")) {
            if (!nj["metadata"].is_object()) {
                return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Invalid metadata object");
            }
            for (const auto& [k, v] : nj["metadata"].items()) {
                if (!v.is_string()) {
                    return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "Metadata values must be strings");
                }
                node.metadata[k] = v.get<std::string>();
            }
        }
        loaded.nodes_.push_back(std::move(node));
    }

    // Validate parent references and cycles
    for (const auto& node : loaded.nodes_) {
        if (node.parentId.has_value()) {
            if (nodeIds.count(*node.parentId) == 0) {
                return CommandResult::failure(commandId, "load_apro", ErrorCode::NOT_FOUND, "Node references missing parent: " + *node.parentId);
            }
            if (loaded.wouldCreateParentCycle(node.id, *node.parentId)) {
                return CommandResult::failure(commandId, "load_apro", ErrorCode::PARENT_CYCLE, "Parent cycle detected in .apro file");
            }
        }
    }

    // Selection & active camera references
    if (j.contains("activeCameraId") && !j["activeCameraId"].is_null()) {
        if (!j["activeCameraId"].is_string() || nodeIds.count(j["activeCameraId"].get<std::string>()) == 0) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::NOT_FOUND, "activeCameraId references missing node");
        }
        loaded.activeCameraId_ = j["activeCameraId"].get<std::string>();
    }
    if (j.contains("activeObjectId") && !j["activeObjectId"].is_null()) {
        if (!j["activeObjectId"].is_string() || nodeIds.count(j["activeObjectId"].get<std::string>()) == 0) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::NOT_FOUND, "activeObjectId references missing node");
        }
        loaded.activeObjectId_ = j["activeObjectId"].get<std::string>();
    }
    if (j.contains("selectedIds")) {
        if (!j["selectedIds"].is_array()) {
            return CommandResult::failure(commandId, "load_apro", ErrorCode::INVALID_ARGUMENT, "selectedIds must be an array");
        }
        std::unordered_set<std::string> seenSelected;
        for (const auto& sid : j["selectedIds"]) {
            if (!sid.is_string() || nodeIds.count(sid.get<std::string>()) == 0) {
                return CommandResult::failure(commandId, "load_apro", ErrorCode::NOT_FOUND, "selectedIds references missing node");
            }
            const std::string id = sid.get<std::string>();
            if (seenSelected.insert(id).second) {
                loaded.selectedIds_.push_back(id);
            }
        }
    }

    loaded.ensureRootCollection();
    outScene = std::move(loaded);
    return CommandResult::success(commandId, "load_apro", "Loaded .apro scene");
}

CommandResult Scene::saveAproAtomic(
    const std::string& fullPath,
    const AproSaveFaultHook& faultHook,
    const std::string& commandId,
    std::size_t* bytesWrittenOut) const {
    if (fullPath.empty()) {
        return CommandResult::failure(commandId, "save_or_export", ErrorCode::INVALID_ARGUMENT, "Target path is empty");
    }

    const std::string payload = toAproJson().dump(2);
    const std::string tmpPath = fullPath + ".tmp";

    const int fd = ::open(tmpPath.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd < 0) {
        return CommandResult::failure(
            commandId, "save_or_export", ErrorCode::IO_ERROR,
            "Failed to open temp file '" + tmpPath + "': " + std::strerror(errno));
    }

    if (!writeAll(fd, payload.data(), payload.size())) {
        const int err = errno;
        ::close(fd);
        ::unlink(tmpPath.c_str());
        return CommandResult::failure(
            commandId, "save_or_export", ErrorCode::IO_ERROR,
            "Failed to write temp file: " + std::string(std::strerror(err)));
    }

    if (::fsync(fd) != 0) {
        const int err = errno;
        ::close(fd);
        ::unlink(tmpPath.c_str());
        return CommandResult::failure(
            commandId, "save_or_export", ErrorCode::IO_ERROR,
            "fsync failed on temp file: " + std::string(std::strerror(err)));
    }

    if (::close(fd) != 0) {
        const int err = errno;
        ::unlink(tmpPath.c_str());
        return CommandResult::failure(
            commandId, "save_or_export", ErrorCode::IO_ERROR,
            "close failed on temp file: " + std::string(std::strerror(err)));
    }

    // Fault-injection hook for deterministic atomic-failure unit tests
    if (faultHook.beforeRename && !faultHook.beforeRename(tmpPath)) {
        ::unlink(tmpPath.c_str());
        return CommandResult::failure(
            commandId, "save_or_export", ErrorCode::IO_ERROR,
            "Simulated atomic write failure before rename");
    }

    // Verify exact byte count and full JSON manifest on the written temp file
    struct stat st{};
    if (::stat(tmpPath.c_str(), &st) != 0 ||
        static_cast<std::size_t>(st.st_size) != payload.size()) {
        ::unlink(tmpPath.c_str());
        return CommandResult::failure(
            commandId, "save_or_export", ErrorCode::IO_ERROR,
            "Written temp file size verification failed");
    }
    {
        std::ifstream verifyIn(tmpPath, std::ios::binary);
        std::string verifyPayload(payload.size(), '\0');
        verifyIn.read(verifyPayload.data(), static_cast<std::streamsize>(verifyPayload.size()));
        const std::size_t readBytes = static_cast<std::size_t>(verifyIn.gcount());
        const bool hasExtra = verifyIn.peek() != std::char_traits<char>::eof();
        const bool hasNul = verifyPayload.find('\0') != std::string::npos;
        const nlohmann::json parsed = (readBytes == payload.size() && !hasExtra && !hasNul)
            ? nlohmann::json::parse(verifyPayload.begin(), verifyPayload.end(), nullptr, /*allow_exceptions=*/false)
            : nlohmann::json(nlohmann::json::value_t::discarded);
        const bool validManifest =
            !parsed.is_discarded() &&
            parsed.is_object() &&
            parsed.value("format", std::string{}) == "apro" &&
            parsed.contains("schemaVersion") &&
            parsed["schemaVersion"].is_number_integer() &&
            parsed["schemaVersion"].get<int>() == 1 &&
            parsed.value("coordinateSystem", std::string{}) == "+Y_up";
        if (!validManifest) {
            ::unlink(tmpPath.c_str());
            return CommandResult::failure(
                commandId, "save_or_export", ErrorCode::IO_ERROR,
                "Written temp file JSON verification failed");
        }
    }

    if (::rename(tmpPath.c_str(), fullPath.c_str()) != 0) {
        const int err = errno;
        ::unlink(tmpPath.c_str());
        return CommandResult::failure(
            commandId, "save_or_export", ErrorCode::IO_ERROR,
            "Atomic rename failed: " + std::string(std::strerror(err)));
    }

    // Best-effort parent directory fsync
    const std::filesystem::path p(fullPath);
    const std::string parentDir = p.has_parent_path() ? p.parent_path().string() : ".";
    const int dirFd = ::open(parentDir.c_str(), O_RDONLY);
    if (dirFd >= 0) {
        ::fsync(dirFd);
        ::close(dirFd);
    }

    if (bytesWrittenOut) *bytesWrittenOut = payload.size();
    return CommandResult::success(
        commandId, "save_or_export",
        "Saved .apro atomically (" + std::to_string(payload.size()) + " bytes)",
        nlohmann::json{
            {"format", "apro"},
            {"path", fullPath},
            {"bytes", payload.size()}
        });
}

CommandResult Scene::loadApro(const std::string& fullPath, const std::string& commandId) {
    struct stat st{};
    if (::stat(fullPath.c_str(), &st) != 0) {
        return CommandResult::failure(
            commandId, "load_apro", ErrorCode::IO_ERROR,
            "Cannot stat file '" + fullPath + "': " + std::strerror(errno));
    }
    if (st.st_size < 0 || static_cast<std::size_t>(st.st_size) > kMaxAproBytes) {
        return CommandResult::failure(
            commandId, "load_apro", ErrorCode::IO_ERROR,
            "File exceeds maximum .apro manifest size limit (64 MB)");
    }

    std::ifstream in(fullPath, std::ios::binary);
    if (!in.is_open()) {
        return CommandResult::failure(
            commandId, "load_apro", ErrorCode::IO_ERROR,
            "Cannot open file '" + fullPath + "'");
    }
    std::string content(static_cast<std::size_t>(st.st_size), '\0');
    in.read(content.data(), static_cast<std::streamsize>(content.size()));
    if (static_cast<std::size_t>(in.gcount()) != content.size()) {
        return CommandResult::failure(
            commandId, "load_apro", ErrorCode::IO_ERROR,
            "Short read while reading '" + fullPath + "'");
    }

    if (content.find('\0') != std::string::npos) {
        return CommandResult::failure(
            commandId, "load_apro", ErrorCode::IO_ERROR,
            "File contains embedded NUL byte");
    }

    if (!isValidUtf8(content)) {
        return CommandResult::failure(
            commandId, "load_apro", ErrorCode::IO_ERROR,
            "File is not valid UTF-8");
    }

    const nlohmann::json parsed = nlohmann::json::parse(content.begin(), content.end(), nullptr, /*allow_exceptions=*/false);
    if (parsed.is_discarded()) {
        return CommandResult::failure(
            commandId, "load_apro", ErrorCode::INVALID_ARGUMENT,
            "Corrupt .apro JSON");
    }

    // Parse into fresh Scene so *this is never mutated on error
    Scene candidate;
    candidate.setExportDir(exportDir_);
    CommandResult res = fromAproJson(parsed, candidate, commandId);
    if (!res.ok) return res;

    *this = std::move(candidate);
    return CommandResult::success(
        commandId, "load_apro",
        "Loaded .apro scene from '" + fullPath + "'",
        nlohmann::json{{"path", fullPath}, {"objectCount", nodes_.size()}, {"collectionCount", collections_.size()}});
}

} // namespace animpro::scene
