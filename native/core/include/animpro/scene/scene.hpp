#pragma once

#include "animpro/math/mat4.hpp"
#include "animpro/scene/types.hpp"

#include <functional>
#include <map>
#include <optional>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <vector>

namespace animpro::scene {

struct ReparentOptions {
    bool keepWorldTransform = true;
};

struct TransformUpdate {
    std::optional<math::Vec3> location;
    std::optional<math::Vec3> rotationDeg;
    std::optional<math::Vec3> scale;
};

struct FlagsUpdate {
    std::optional<std::string> name;
    std::optional<bool> visible;
    std::optional<bool> locked;
    std::optional<bool> renderable;
    std::optional<bool> wireframe;
};

struct DuplicateOptions {
    bool linkedMesh = false;
    std::optional<math::Vec3> location;
    std::optional<std::string> name;
};

struct AproSaveFaultHook {
    // If set, invoked before rename() with temp file path; return false to simulate write/sync failure.
    std::function<bool(const std::string& tmpPath)> beforeRename;
};

class Scene {
public:
    static constexpr const char* kRootCollectionId = "col_scene";
    static constexpr const char* kRootCollectionName = "Scene Collection";

    Scene();

    void clear(bool keepDefaults = true);

    // Collections
    CommandResult createCollection(
        const std::string& name,
        const std::optional<std::string>& parentCollectionId = std::nullopt,
        const std::optional<std::string>& explicitId = std::nullopt,
        const std::string& commandId = "");
    const Collection* findCollection(const std::string& id) const;
    const std::vector<Collection>& collections() const noexcept { return collections_; }
    std::vector<Collection>& collectionsMut() noexcept { return collections_; }
    bool setCollectionFlags(const std::string& id, const NodeFlags& flags);

    // Direct C++ node creation (used by tests, fixtures, and future M2/M3 commands)
    CommandResult createNode(const CreateNodeDesc& desc, const std::string& commandId = "");
    const SceneNode* findNode(const std::string& id) const;
    SceneNode* findNodeMut(const std::string& id);
    const std::vector<SceneNode>& nodes() const noexcept { return nodes_; }
    std::vector<std::string> getChildIds(const std::string& parentId) const;

    // Hierarchy & transforms
    math::Mat4 getWorldMatrix(const std::string& objectId) const;
    bool wouldCreateParentCycle(const std::string& childId, const std::string& candidateParentId) const;
    CommandResult reparentObject(
        const std::string& objectId,
        const std::optional<std::string>& parentId,
        bool keepWorldTransform = true,
        const std::string& commandId = "");
    CommandResult setTransform(
        const std::string& objectId,
        const TransformUpdate& update,
        const std::string& commandId = "");
    CommandResult setObjectFlags(
        const std::string& objectId,
        const FlagsUpdate& update,
        const std::string& commandId = "");

    // Effective cascaded visibility / lock / renderable / wireframe flags
    NodeFlags getEffectiveFlags(const std::string& objectId) const;

    // Search & filter
    std::vector<const SceneNode*> queryNodes(
        const std::string& substringQuery = "",
        std::optional<ObjectType> typeFilter = std::nullopt,
        std::optional<std::string> collectionFilter = std::nullopt) const;

    // Selection
    CommandResult setSelection(
        const std::vector<std::string>& ids,
        const std::optional<std::string>& activeId = std::nullopt);
    CommandResult selectSingle(const std::string& id);
    void clearSelection();
    const std::vector<std::string>& selectedIds() const noexcept { return selectedIds_; }
    const std::optional<std::string>& activeObjectId() const noexcept { return activeObjectId_; }
    const std::optional<std::string>& activeCameraId() const noexcept { return activeCameraId_; }
    void setActiveCameraId(const std::optional<std::string>& id) { activeCameraId_ = id; }

    // Duplicate & delete
    CommandResult duplicateObject(
        const std::string& objectId,
        const DuplicateOptions& opts = {},
        const std::string& commandId = "");
    CommandResult deleteObject(
        const std::string& objectId,
        bool deleteChildren = false,
        const std::string& commandId = "");

    // Timeline metadata
    double currentFrame() const noexcept { return currentFrame_; }
    bool setFrame(double frame) noexcept;
    double fps() const noexcept { return fps_; }
    void setFps(double fps) noexcept { fps_ = fps; }
    int startFrame() const noexcept { return startFrame_; }
    void setStartFrame(int f) noexcept { startFrame_ = f; }
    int endFrame() const noexcept { return endFrame_; }
    void setEndFrame(int f) noexcept { endFrame_ = f; }

    // Export directory for save_or_export command
    const std::string& exportDir() const noexcept { return exportDir_; }
    void setExportDir(std::string dir) { exportDir_ = std::move(dir); }

    // Deterministic ID counter access (used by .apro serializer)
    uint64_t nextId() const noexcept { return nextId_; }
    void setNextId(uint64_t id) noexcept { nextId_ = id; }
    uint64_t nextMeshId() const noexcept { return nextMeshId_; }
    void setNextMeshId(uint64_t id) noexcept { nextMeshId_ = id; }

    // Snapshot / summary serialization
    nlohmann::json buildSummaryJson(
        int maxObjects = 200,
        bool includeKeyframes = false,
        bool includeMaterials = false) const;
    nlohmann::json buildObjectDetailsJson(const std::string& objectId) const;

    // .apro atomic I/O (defined in apro_io.cpp)
    CommandResult saveAproAtomic(
        const std::string& fullPath,
        const AproSaveFaultHook& faultHook = {},
        const std::string& commandId = "",
        std::size_t* bytesWrittenOut = nullptr) const;
    CommandResult loadApro(const std::string& fullPath, const std::string& commandId = "");

    // Direct serialization helpers
    nlohmann::json toAproJson() const;
    static CommandResult fromAproJson(const nlohmann::json& j, Scene& outScene, const std::string& commandId = "");

private:
    std::string allocateObjectId();
    std::string allocateCollectionId();
    std::string allocateMeshDataId();
    std::unordered_set<std::string> existingNodeNames() const;
    std::unordered_set<std::string> existingCollectionNames() const;
    bool wouldCreateCollectionCycle(const std::string& colId, const std::string& candidateParentId) const;
    void ensureRootCollection();

    std::vector<Collection> collections_;
    std::vector<SceneNode> nodes_;
    std::vector<std::string> selectedIds_;
    std::optional<std::string> activeObjectId_;
    std::optional<std::string> activeCameraId_;

    double currentFrame_ = 0.0;
    double fps_ = 24.0;
    int startFrame_ = 0;
    int endFrame_ = 240;

    uint64_t nextId_ = 1;
    uint64_t nextMeshId_ = 1;
    std::string exportDir_ = ".";
};

} // namespace animpro::scene
