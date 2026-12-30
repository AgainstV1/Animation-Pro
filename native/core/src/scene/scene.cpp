#include "animpro/scene/scene.hpp"
#include "animpro/scene/naming.hpp"

#include <algorithm>
#include <cctype>
#include <cstdio>

namespace animpro::scene {

std::string objectTypeName(ObjectType type) {
    switch (type) {
        case ObjectType::Mesh:     return "mesh";
        case ObjectType::Curve:    return "curve";
        case ObjectType::Light:    return "light";
        case ObjectType::Camera:   return "camera";
        case ObjectType::Armature: return "armature";
        case ObjectType::Empty:    return "empty";
        case ObjectType::Particle: return "particle";
    }
    return "empty";
}

bool parseObjectType(const std::string& s, ObjectType& out) {
    if (s == "mesh")     { out = ObjectType::Mesh; return true; }
    if (s == "curve")    { out = ObjectType::Curve; return true; }
    if (s == "light")    { out = ObjectType::Light; return true; }
    if (s == "camera")   { out = ObjectType::Camera; return true; }
    if (s == "armature") { out = ObjectType::Armature; return true; }
    if (s == "empty")    { out = ObjectType::Empty; return true; }
    if (s == "particle") { out = ObjectType::Particle; return true; }
    return false;
}

std::string errorCodeName(ErrorCode code) {
    switch (code) {
        case ErrorCode::OK:                   return "OK";
        case ErrorCode::INVALID_ARGUMENT:     return "INVALID_ARGUMENT";
        case ErrorCode::NOT_FOUND:            return "NOT_FOUND";
        case ErrorCode::DUPLICATE_ID:         return "DUPLICATE_ID";
        case ErrorCode::PARENT_CYCLE:         return "PARENT_CYCLE";
        case ErrorCode::SHADER_CYCLE:         return "SHADER_CYCLE";
        case ErrorCode::CONSTRAINT_CYCLE:     return "CONSTRAINT_CYCLE";
        case ErrorCode::TOPOLOGY_MISMATCH:    return "TOPOLOGY_MISMATCH";
        case ErrorCode::POLY_BUDGET_EXCEEDED: return "POLY_BUDGET_EXCEEDED";
        case ErrorCode::CSG_NON_MANIFOLD:     return "CSG_NON_MANIFOLD";
        case ErrorCode::UNSUPPORTED_TOOL:     return "UNSUPPORTED_TOOL";
        case ErrorCode::CANCELLED:            return "CANCELLED";
        case ErrorCode::OUT_OF_MEMORY:        return "OUT_OF_MEMORY";
        case ErrorCode::IO_ERROR:             return "IO_ERROR";
        case ErrorCode::RENDER_ERROR:         return "RENDER_ERROR";
    }
    return "INVALID_ARGUMENT";
}

nlohmann::json CommandResult::toJson() const {
    return nlohmann::json{
        {"commandId", commandId},
        {"ok", ok},
        {"tool", tool},
        {"code", errorCodeName(code)},
        {"message", message},
        {"data", data.is_null() ? nlohmann::json::object() : data},
        {"warnings", warnings}
    };
}

static std::string toLowerAscii(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return s;
}

static nlohmann::json flagsToJson(const NodeFlags& f) {
    return nlohmann::json{
        {"visible", f.visible},
        {"locked", f.locked},
        {"renderable", f.renderable},
        {"wireframe", f.wireframe}
    };
}

static nlohmann::json vec3ToJson(const math::Vec3& v) {
    return nlohmann::json::array({v.x, v.y, v.z});
}

static nlohmann::json quatToJson(const math::Quat& q) {
    return nlohmann::json::array({q.x, q.y, q.z, q.w});
}

Scene::Scene() {
    clear(true);
}

void Scene::ensureRootCollection() {
    if (findCollection(kRootCollectionId) == nullptr) {
        Collection root{};
        root.id = kRootCollectionId;
        root.name = kRootCollectionName;
        root.parentCollectionId = std::nullopt;
        collections_.insert(collections_.begin(), root);
    }
}

void Scene::clear(bool keepDefaults) {
    collections_.clear();
    nodes_.clear();
    selectedIds_.clear();
    activeObjectId_.reset();
    activeCameraId_.reset();
    currentFrame_ = 0.0;
    fps_ = 24.0;
    startFrame_ = 0;
    endFrame_ = 240;
    nextId_ = 1;
    nextMeshId_ = 1;

    ensureRootCollection();

    if (keepDefaults) {
        CreateNodeDesc cam{};
        cam.name = "Camera";
        cam.type = ObjectType::Camera;
        cam.collectionId = kRootCollectionId;
        cam.localTransform.location = {0.0f, 2.0f, 6.0f};
        cam.localTransform.rotation = math::Quat::fromEulerDegXYZ({-15.0f, 0.0f, 0.0f});
        cam.localTransform.scale = math::Vec3::one();
        createNode(cam);

        CreateNodeDesc sun{};
        sun.name = "Sun";
        sun.type = ObjectType::Light;
        sun.collectionId = kRootCollectionId;
        sun.localTransform.location = {4.0f, 6.0f, 4.0f};
        sun.localTransform.rotation = math::Quat::fromEulerDegXYZ({-45.0f, 35.0f, 0.0f});
        sun.localTransform.scale = math::Vec3::one();
        createNode(sun);
    }
}

std::string Scene::allocateObjectId() {
    char buf[32];
    while (true) {
        std::snprintf(buf, sizeof(buf), "obj_%04llu", static_cast<unsigned long long>(nextId_++));
        std::string id(buf);
        if (findNode(id) == nullptr) return id;
    }
}

std::string Scene::allocateCollectionId() {
    char buf[32];
    while (true) {
        std::snprintf(buf, sizeof(buf), "col_%04llu", static_cast<unsigned long long>(nextId_++));
        std::string id(buf);
        if (findCollection(id) == nullptr) return id;
    }
}

std::string Scene::allocateMeshDataId() {
    char buf[32];
    while (true) {
        std::snprintf(buf, sizeof(buf), "mesh_%04llu", static_cast<unsigned long long>(nextMeshId_++));
        std::string id(buf);
        const bool exists = std::any_of(
            nodes_.begin(),
            nodes_.end(),
            [&](const SceneNode& n) { return n.meshDataId.has_value() && *n.meshDataId == id; });
        if (!exists) return id;
    }
}

std::unordered_set<std::string> Scene::existingNodeNames() const {
    std::unordered_set<std::string> s;
    s.reserve(nodes_.size());
    for (const auto& n : nodes_) s.insert(n.name);
    return s;
}

std::unordered_set<std::string> Scene::existingCollectionNames() const {
    std::unordered_set<std::string> s;
    s.reserve(collections_.size());
    for (const auto& c : collections_) s.insert(c.name);
    return s;
}

const Collection* Scene::findCollection(const std::string& id) const {
    for (const auto& c : collections_) {
        if (c.id == id) return &c;
    }
    return nullptr;
}

bool Scene::setCollectionFlags(const std::string& id, const NodeFlags& flags) {
    for (auto& c : collections_) {
        if (c.id == id) {
            c.flags = flags;
            return true;
        }
    }
    return false;
}

bool Scene::wouldCreateCollectionCycle(const std::string& colId, const std::string& candidateParentId) const {
    if (colId == candidateParentId) return true;
    std::unordered_set<std::string> visited;
    std::optional<std::string> cur = candidateParentId;
    while (cur.has_value()) {
        if (*cur == colId) return true;
        if (!visited.insert(*cur).second) return true;
        const Collection* c = findCollection(*cur);
        if (!c) break;
        cur = c->parentCollectionId;
    }
    return false;
}

CommandResult Scene::createCollection(
    const std::string& name,
    const std::optional<std::string>& parentCollectionId,
    const std::optional<std::string>& explicitId,
    const std::string& commandId) {
    std::string err;
    if (!validateName(name, &err, 64)) {
        return CommandResult::failure(commandId, "create_collection", ErrorCode::INVALID_ARGUMENT, err);
    }
    if (parentCollectionId.has_value()) {
        if (!validateId(*parentCollectionId, &err)) {
            return CommandResult::failure(commandId, "create_collection", ErrorCode::INVALID_ARGUMENT, err);
        }
        if (findCollection(*parentCollectionId) == nullptr) {
            return CommandResult::failure(
                commandId, "create_collection", ErrorCode::NOT_FOUND,
                "Parent collection '" + *parentCollectionId + "' not found");
        }
    }

    std::string id;
    if (explicitId.has_value()) {
        if (!validateId(*explicitId, &err)) {
            return CommandResult::failure(commandId, "create_collection", ErrorCode::INVALID_ARGUMENT, err);
        }
        if (findCollection(*explicitId) != nullptr) {
            return CommandResult::failure(
                commandId, "create_collection", ErrorCode::DUPLICATE_ID,
                "Collection ID '" + *explicitId + "' already exists");
        }
        id = *explicitId;
    } else {
        id = allocateCollectionId();
    }

    if (parentCollectionId && wouldCreateCollectionCycle(id, *parentCollectionId)) {
        return CommandResult::failure(
            commandId, "create_collection", ErrorCode::PARENT_CYCLE,
            "Collection parent relationship would create a cycle");
    }

    const std::string uniqueName = makeUniqueName(name, existingCollectionNames());
    Collection col{};
    col.id = id;
    col.name = uniqueName;
    col.parentCollectionId = parentCollectionId.value_or(kRootCollectionId);
    collections_.push_back(col);

    return CommandResult::success(
        commandId, "create_collection",
        "Created collection '" + uniqueName + "' (id: " + id + ")",
        nlohmann::json{
            {"collectionId", id},
            {"name", uniqueName},
            {"parentCollectionId", col.parentCollectionId.has_value()
                ? nlohmann::json(*col.parentCollectionId)
                : nlohmann::json(nullptr)}
        });
}

CommandResult Scene::createNode(const CreateNodeDesc& desc, const std::string& commandId) {
    std::string err;
    if (!validateName(desc.name, &err, 128)) {
        return CommandResult::failure(commandId, "create_node", ErrorCode::INVALID_ARGUMENT, err);
    }
    if (!desc.localTransform.isFinite()) {
        return CommandResult::failure(
            commandId, "create_node", ErrorCode::INVALID_ARGUMENT,
            "Transform contains NaN or Infinity");
    }
    if (findCollection(desc.collectionId) == nullptr) {
        return CommandResult::failure(
            commandId, "create_node", ErrorCode::NOT_FOUND,
            "Collection '" + desc.collectionId + "' not found");
    }
    if (desc.parentId.has_value() && findNode(*desc.parentId) == nullptr) {
        return CommandResult::failure(
            commandId, "create_node", ErrorCode::NOT_FOUND,
            "Parent object '" + *desc.parentId + "' not found");
    }

    std::string id;
    if (desc.explicitId.has_value()) {
        if (!validateId(*desc.explicitId, &err)) {
            return CommandResult::failure(commandId, "create_node", ErrorCode::INVALID_ARGUMENT, err);
        }
        if (findNode(*desc.explicitId) != nullptr) {
            return CommandResult::failure(
                commandId, "create_node", ErrorCode::DUPLICATE_ID,
                "Object ID '" + *desc.explicitId + "' already exists");
        }
        id = *desc.explicitId;
    } else {
        id = allocateObjectId();
    }

    SceneNode node{};
    node.id = id;
    node.name = makeUniqueName(desc.name, existingNodeNames());
    node.type = desc.type;
    node.collectionId = desc.collectionId;
    node.parentId = desc.parentId;
    node.localTransform = desc.localTransform;
    node.localTransform.rotation = node.localTransform.rotation.normalized();
    node.flags = desc.flags;
    node.meshDataId = desc.meshDataId;
    node.metadata = desc.metadata;

    nodes_.push_back(node);

    if (node.type == ObjectType::Camera && !activeCameraId_.has_value()) {
        activeCameraId_ = node.id;
    }

    return CommandResult::success(
        commandId, "create_node",
        "Created node '" + node.name + "' (id: " + node.id + ")",
        nlohmann::json{{"objectId", node.id}, {"name", node.name}});
}

const SceneNode* Scene::findNode(const std::string& id) const {
    for (const auto& n : nodes_) {
        if (n.id == id) return &n;
    }
    return nullptr;
}

SceneNode* Scene::findNodeMut(const std::string& id) {
    for (auto& n : nodes_) {
        if (n.id == id) return &n;
    }
    return nullptr;
}

std::vector<std::string> Scene::getChildIds(const std::string& parentId) const {
    std::vector<std::string> children;
    for (const auto& n : nodes_) {
        if (n.parentId.has_value() && *n.parentId == parentId) {
            children.push_back(n.id);
        }
    }
    return children;
}

math::Mat4 Scene::getWorldMatrix(const std::string& objectId) const {
    std::vector<const SceneNode*> chain;
    std::unordered_set<std::string> visited;
    std::optional<std::string> cur = objectId;
    while (cur.has_value()) {
        if (!visited.insert(*cur).second) break;
        const SceneNode* n = findNode(*cur);
        if (!n) break;
        chain.push_back(n);
        cur = n->parentId;
    }
    math::Mat4 world = math::Mat4::identity();
    for (auto it = chain.rbegin(); it != chain.rend(); ++it) {
        world = world * (*it)->localTransform.toMatrix();
    }
    return world;
}

bool Scene::wouldCreateParentCycle(const std::string& childId, const std::string& candidateParentId) const {
    if (childId == candidateParentId) return true;
    std::unordered_set<std::string> visited;
    std::optional<std::string> cur = candidateParentId;
    while (cur.has_value()) {
        if (*cur == childId) return true;
        if (!visited.insert(*cur).second) return true;
        const SceneNode* n = findNode(*cur);
        if (!n) break;
        cur = n->parentId;
    }
    return false;
}

CommandResult Scene::reparentObject(
    const std::string& objectId,
    const std::optional<std::string>& parentId,
    bool keepWorldTransform,
    const std::string& commandId) {
    SceneNode* node = findNodeMut(objectId);
    if (!node) {
        return CommandResult::failure(
            commandId, "reparent_object", ErrorCode::NOT_FOUND,
            "Object '" + objectId + "' not found");
    }
    if (parentId.has_value()) {
        if (findNode(*parentId) == nullptr) {
            return CommandResult::failure(
                commandId, "reparent_object", ErrorCode::NOT_FOUND,
                "Parent object '" + *parentId + "' not found");
        }
        if (wouldCreateParentCycle(objectId, *parentId)) {
            return CommandResult::failure(
                commandId, "reparent_object", ErrorCode::PARENT_CYCLE,
                "Reparenting '" + objectId + "' under '" + *parentId + "' would create a parent cycle");
        }
    }

    std::vector<std::string> warnings;
    math::Transform newLocal = node->localTransform;

    if (keepWorldTransform) {
        const math::Mat4 childWorld = getWorldMatrix(objectId);
        const math::Mat4 parentWorld = parentId.has_value()
            ? getWorldMatrix(*parentId)
            : math::Mat4::identity();
        bool invOk = false;
        const math::Mat4 invParent = parentWorld.inverse(&invOk);
        if (!invOk) {
            warnings.emplace_back("SINGULAR_PARENT_TRANSFORM: Parent matrix is non-invertible; kept prior local transform.");
        } else {
            const math::DecomposeResult decomp = math::decomposeMatrix(invParent * childWorld);
            if (decomp.singular) {
                warnings.emplace_back("SINGULAR_PARENT_TRANSFORM: Decomposed local transform is singular; kept prior local transform.");
            } else {
                newLocal = decomp.transform;
                if (decomp.hadShear) {
                    warnings.emplace_back("SHEAR_DROPPED: Parent non-uniform scale combined with rotated child introduced shear; TRS decomposition dropped shear.");
                }
                if (decomp.negativeScale) {
                    warnings.emplace_back("NEGATIVE_SCALE: Decomposed transform contains negative scale.");
                }
            }
        }
    }

    node->parentId = parentId;
    node->localTransform = newLocal;

    return CommandResult::success(
        commandId, "reparent_object",
        parentId.has_value()
            ? "Reparented '" + node->name + "' under '" + *parentId + "'"
            : "Unparented '" + node->name + "' to scene root",
        nlohmann::json{
            {"objectId", node->id},
            {"parentId", parentId.has_value() ? nlohmann::json(*parentId) : nlohmann::json(nullptr)},
            {"keepWorldTransform", keepWorldTransform},
            {"location", vec3ToJson(node->localTransform.location)},
            {"rotationDeg", vec3ToJson(node->localTransform.rotation.toEulerDegXYZ())},
            {"scale", vec3ToJson(node->localTransform.scale)}
        },
        std::move(warnings));
}

CommandResult Scene::setTransform(
    const std::string& objectId,
    const TransformUpdate& update,
    const std::string& commandId) {
    SceneNode* node = findNodeMut(objectId);
    if (!node) {
        return CommandResult::failure(
            commandId, "set_transform", ErrorCode::NOT_FOUND,
            "Object '" + objectId + "' not found");
    }
    if (!update.location && !update.rotationDeg && !update.scale) {
        return CommandResult::failure(
            commandId, "set_transform", ErrorCode::INVALID_ARGUMENT,
            "At least one of location, rotationDeg, or scale must be specified");
    }
    if (update.location && !update.location->isFinite()) {
        return CommandResult::failure(
            commandId, "set_transform", ErrorCode::INVALID_ARGUMENT,
            "location contains NaN or Infinity");
    }
    if (update.rotationDeg && !update.rotationDeg->isFinite()) {
        return CommandResult::failure(
            commandId, "set_transform", ErrorCode::INVALID_ARGUMENT,
            "rotationDeg contains NaN or Infinity");
    }
    if (update.scale && !update.scale->isFinite()) {
        return CommandResult::failure(
            commandId, "set_transform", ErrorCode::INVALID_ARGUMENT,
            "scale contains NaN or Infinity");
    }

    std::vector<std::string> warnings;
    if (update.location) {
        node->localTransform.location = *update.location;
    }
    if (update.rotationDeg) {
        node->localTransform.rotation = math::Quat::fromEulerDegXYZ(*update.rotationDeg);
    }
    if (update.scale) {
        bool cx = false, cy = false, cz = false;
        const float sx = math::clampScale(update.scale->x, &cx);
        const float sy = math::clampScale(update.scale->y, &cy);
        const float sz = math::clampScale(update.scale->z, &cz);
        node->localTransform.scale = {sx, sy, sz};
        if (cx || cy || cz) {
            warnings.emplace_back("SCALE_CLAMPED: Scale magnitude clamped to minimum 1e-4 to avoid singular matrices.");
        }
    }

    return CommandResult::success(
        commandId, "set_transform",
        "Updated transform for '" + node->name + "'",
        nlohmann::json{
            {"objectId", node->id},
            {"location", vec3ToJson(node->localTransform.location)},
            {"rotationDeg", vec3ToJson(node->localTransform.rotation.toEulerDegXYZ())},
            {"rotationQuat", quatToJson(node->localTransform.rotation)},
            {"scale", vec3ToJson(node->localTransform.scale)}
        },
        std::move(warnings));
}

CommandResult Scene::setObjectFlags(
    const std::string& objectId,
    const FlagsUpdate& update,
    const std::string& commandId) {
    SceneNode* node = findNodeMut(objectId);
    if (!node) {
        return CommandResult::failure(
            commandId, "set_object_flags", ErrorCode::NOT_FOUND,
            "Object '" + objectId + "' not found");
    }
    if (!update.name && !update.visible && !update.locked && !update.renderable && !update.wireframe) {
        return CommandResult::failure(
            commandId, "set_object_flags", ErrorCode::INVALID_ARGUMENT,
            "At least one of name, visible, locked, renderable, or wireframe must be specified");
    }
    if (update.name) {
        std::string err;
        if (!validateName(*update.name, &err, 64)) {
            return CommandResult::failure(commandId, "set_object_flags", ErrorCode::INVALID_ARGUMENT, err);
        }
        const std::string newUnique = makeUniqueName(*update.name, existingNodeNames(), node->name);
        node->name = newUnique;
    }
    if (update.visible) node->flags.visible = *update.visible;
    if (update.locked) node->flags.locked = *update.locked;
    if (update.renderable) node->flags.renderable = *update.renderable;
    if (update.wireframe) node->flags.wireframe = *update.wireframe;

    return CommandResult::success(
        commandId, "set_object_flags",
        "Updated flags for '" + node->name + "'",
        nlohmann::json{
            {"objectId", node->id},
            {"name", node->name},
            {"visible", node->flags.visible},
            {"locked", node->flags.locked},
            {"renderable", node->flags.renderable},
            {"wireframe", node->flags.wireframe}
        });
}

NodeFlags Scene::getEffectiveFlags(const std::string& objectId) const {
    NodeFlags eff{};
    const SceneNode* target = findNode(objectId);
    if (!target) {
        eff.visible = false;
        eff.renderable = false;
        return eff;
    }

    // Walk node parent chain
    std::unordered_set<std::string> visitedNodes;
    std::optional<std::string> curNode = objectId;
    while (curNode.has_value()) {
        if (!visitedNodes.insert(*curNode).second) break;
        const SceneNode* n = findNode(*curNode);
        if (!n) break;
        eff.visible = eff.visible && n->flags.visible;
        eff.renderable = eff.renderable && n->flags.renderable;
        eff.locked = eff.locked || n->flags.locked;
        eff.wireframe = eff.wireframe || n->flags.wireframe;

        // Walk collection chain for each ancestor node
        std::unordered_set<std::string> visitedCols;
        std::optional<std::string> curCol = n->collectionId;
        while (curCol.has_value()) {
            if (!visitedCols.insert(*curCol).second) break;
            const Collection* c = findCollection(*curCol);
            if (!c) break;
            eff.visible = eff.visible && c->flags.visible;
            eff.renderable = eff.renderable && c->flags.renderable;
            eff.locked = eff.locked || c->flags.locked;
            eff.wireframe = eff.wireframe || c->flags.wireframe;
            curCol = c->parentCollectionId;
        }
        curNode = n->parentId;
    }
    return eff;
}

std::vector<const SceneNode*> Scene::queryNodes(
    const std::string& substringQuery,
    std::optional<ObjectType> typeFilter,
    std::optional<std::string> collectionFilter) const {
    const std::string q = toLowerAscii(substringQuery);
    std::vector<const SceneNode*> out;
    for (const auto& n : nodes_) {
        if (typeFilter.has_value() && n.type != *typeFilter) continue;
        if (collectionFilter.has_value() && n.collectionId != *collectionFilter) continue;
        if (!q.empty() && toLowerAscii(n.name).find(q) == std::string::npos) continue;
        out.push_back(&n);
    }
    return out;
}

CommandResult Scene::setSelection(
    const std::vector<std::string>& ids,
    const std::optional<std::string>& activeId) {
    for (const auto& id : ids) {
        if (findNode(id) == nullptr) {
            return CommandResult::failure(
                "", "set_selection", ErrorCode::NOT_FOUND,
                "Object '" + id + "' not found");
        }
    }
    if (activeId.has_value() && findNode(*activeId) == nullptr) {
        return CommandResult::failure(
            "", "set_selection", ErrorCode::NOT_FOUND,
            "Active object '" + *activeId + "' not found");
    }

    selectedIds_.clear();
    std::unordered_set<std::string> seen;
    for (const auto& id : ids) {
        if (seen.insert(id).second) selectedIds_.push_back(id);
    }
    if (selectedIds_.empty()) {
        activeObjectId_.reset();
    } else if (activeId.has_value()) {
        activeObjectId_ = *activeId;
        if (seen.find(*activeId) == seen.end()) {
            selectedIds_.push_back(*activeId);
        }
    } else {
        activeObjectId_ = selectedIds_.back();
    }
    return CommandResult::success("", "set_selection", "Selection updated");
}

CommandResult Scene::selectSingle(const std::string& id) {
    return setSelection({id}, id);
}

void Scene::clearSelection() {
    selectedIds_.clear();
    activeObjectId_.reset();
}

CommandResult Scene::duplicateObject(
    const std::string& objectId,
    const DuplicateOptions& opts,
    const std::string& commandId) {
    const SceneNode* src = findNode(objectId);
    if (!src) {
        return CommandResult::failure(
            commandId, "duplicate_object", ErrorCode::NOT_FOUND,
            "Object '" + objectId + "' not found");
    }
    if (opts.location && !opts.location->isFinite()) {
        return CommandResult::failure(
            commandId, "duplicate_object", ErrorCode::INVALID_ARGUMENT,
            "location contains NaN or Infinity");
    }
    std::string desiredName = src->name;
    if (opts.name.has_value()) {
        std::string err;
        if (!validateName(*opts.name, &err, 64)) {
            return CommandResult::failure(commandId, "duplicate_object", ErrorCode::INVALID_ARGUMENT, err);
        }
        desiredName = *opts.name;
    }

    const std::string srcName = src->name;
    SceneNode clone = *src;
    clone.id = allocateObjectId();
    clone.name = makeUniqueName(desiredName, existingNodeNames());
    if (opts.location) {
        clone.localTransform.location = *opts.location;
    }
    if (clone.meshDataId.has_value() && !opts.linkedMesh) {
        clone.meshDataId = allocateMeshDataId();
    }

    nodes_.push_back(clone);

    nlohmann::json data{
        {"objectId", clone.id},
        {"name", clone.name},
        {"sourceObjectId", objectId},
        {"linkedMesh", opts.linkedMesh},
        {"meshDataId", clone.meshDataId.has_value() ? nlohmann::json(*clone.meshDataId) : nlohmann::json(nullptr)}
    };
    return CommandResult::success(
        commandId, "duplicate_object",
        "Duplicated '" + srcName + "' -> '" + clone.name + "' (id: " + clone.id + ")",
        std::move(data));
}

CommandResult Scene::deleteObject(
    const std::string& objectId,
    bool deleteChildren,
    const std::string& commandId) {
    const SceneNode* target = findNode(objectId);
    if (!target) {
        return CommandResult::failure(
            commandId, "delete_object", ErrorCode::NOT_FOUND,
            "Object '" + objectId + "' not found");
    }

    std::vector<std::string> warnings;
    const std::optional<std::string> targetParent = target->parentId;
    std::unordered_set<std::string> toDelete;

    if (deleteChildren) {
        std::vector<std::string> stack{objectId};
        while (!stack.empty()) {
            std::string cur = stack.back();
            stack.pop_back();
            if (!toDelete.insert(cur).second) continue;
            for (const auto& cid : getChildIds(cur)) {
                stack.push_back(cid);
            }
        }
    } else {
        const auto children = getChildIds(objectId);
        for (const auto& cid : children) {
            CommandResult rep = reparentObject(cid, targetParent, true, commandId);
            for (const auto& w : rep.warnings) warnings.push_back(w);
        }
        toDelete.insert(objectId);
    }

    nodes_.erase(
        std::remove_if(nodes_.begin(), nodes_.end(),
                       [&](const SceneNode& n) { return toDelete.count(n.id) > 0; }),
        nodes_.end());

    selectedIds_.erase(
        std::remove_if(selectedIds_.begin(), selectedIds_.end(),
                       [&](const std::string& id) { return toDelete.count(id) > 0; }),
        selectedIds_.end());

    if (activeObjectId_.has_value() && toDelete.count(*activeObjectId_) > 0) {
        activeObjectId_ = selectedIds_.empty() ? std::nullopt : std::optional<std::string>(selectedIds_.back());
    }

    if (activeCameraId_.has_value() && toDelete.count(*activeCameraId_) > 0) {
        std::vector<std::string> remainingCameras;
        for (const auto& n : nodes_) {
            if (n.type == ObjectType::Camera) remainingCameras.push_back(n.id);
        }
        if (!remainingCameras.empty()) {
            std::sort(remainingCameras.begin(), remainingCameras.end());
            activeCameraId_ = remainingCameras.front();
            warnings.emplace_back("ACTIVE_CAMERA_REASSIGNED: Active camera deleted; reassigned to '" + *activeCameraId_ + "'.");
        } else {
            activeCameraId_.reset();
            warnings.emplace_back("NO_ACTIVE_CAMERA: No camera remains in the scene.");
        }
    }

    std::vector<std::string> deletedList(toDelete.begin(), toDelete.end());
    std::sort(deletedList.begin(), deletedList.end());

    return CommandResult::success(
        commandId, "delete_object",
        "Deleted " + std::to_string(deletedList.size()) + " object(s)",
        nlohmann::json{
            {"deletedIds", deletedList},
            {"activeCameraId", activeCameraId_.has_value() ? nlohmann::json(*activeCameraId_) : nlohmann::json(nullptr)}
        },
        std::move(warnings));
}

bool Scene::setFrame(double frame) noexcept {
    if (!math::isFinite(frame)) return false;
    if (frame < 0.0) currentFrame_ = 0.0;
    else if (frame > 100000.0) currentFrame_ = 100000.0;
    else currentFrame_ = frame;
    return true;
}

nlohmann::json Scene::buildSummaryJson(
    int maxObjects,
    bool includeKeyframes,
    bool includeMaterials) const {
    const int clampedMax = (maxObjects <= 0) ? 200 : std::min(maxObjects, 200);

    nlohmann::json colArr = nlohmann::json::array();
    for (const auto& c : collections_) {
        colArr.push_back(nlohmann::json{
            {"id", c.id},
            {"name", c.name},
            {"parentCollectionId", c.parentCollectionId.has_value()
                ? nlohmann::json(*c.parentCollectionId)
                : nlohmann::json(nullptr)},
            {"flags", flagsToJson(c.flags)}
        });
    }

    int renderableCount = 0;
    nlohmann::json objArr = nlohmann::json::array();
    for (std::size_t i = 0; i < nodes_.size(); ++i) {
        const auto& n = nodes_[i];
        const NodeFlags eff = getEffectiveFlags(n.id);
        if (eff.renderable) ++renderableCount;
        if (static_cast<int>(i) < clampedMax) {
            objArr.push_back(nlohmann::json{
                {"id", n.id},
                {"name", n.name},
                {"type", objectTypeName(n.type)},
                {"collectionId", n.collectionId},
                {"parentId", n.parentId.has_value() ? nlohmann::json(*n.parentId) : nlohmann::json(nullptr)},
                {"location", vec3ToJson(n.localTransform.location)},
                {"rotationDeg", vec3ToJson(n.localTransform.rotation.toEulerDegXYZ())},
                {"scale", vec3ToJson(n.localTransform.scale)},
                {"flags", flagsToJson(n.flags)},
                {"effectiveFlags", flagsToJson(eff)},
                {"meshDataId", n.meshDataId.has_value() ? nlohmann::json(*n.meshDataId) : nlohmann::json(nullptr)}
            });
        }
    }

    nlohmann::json summary{
        {"objectCount", nodes_.size()},
        {"returnedObjectCount", objArr.size()},
        {"renderableCount", renderableCount},
        {"collectionCount", collections_.size()},
        {"activeCameraId", activeCameraId_.has_value() ? nlohmann::json(*activeCameraId_) : nlohmann::json(nullptr)},
        {"activeObjectId", activeObjectId_.has_value() ? nlohmann::json(*activeObjectId_) : nlohmann::json(nullptr)},
        {"selectedIds", selectedIds_},
        {"frame", currentFrame_},
        {"fps", fps_},
        {"startFrame", startFrame_},
        {"endFrame", endFrame_},
        {"collections", std::move(colArr)},
        {"objects", std::move(objArr)}
    };

    if (includeKeyframes) summary["keyframes"] = nlohmann::json::array();
    if (includeMaterials) summary["materials"] = nlohmann::json::array();
    return summary;
}

nlohmann::json Scene::buildObjectDetailsJson(const std::string& objectId) const {
    const SceneNode* n = findNode(objectId);
    if (!n) return nlohmann::json(nullptr);
    const math::Mat4 world = getWorldMatrix(objectId);
    const NodeFlags eff = getEffectiveFlags(objectId);
    return nlohmann::json{
        {"id", n->id},
        {"name", n->name},
        {"type", objectTypeName(n->type)},
        {"collectionId", n->collectionId},
        {"parentId", n->parentId.has_value() ? nlohmann::json(*n->parentId) : nlohmann::json(nullptr)},
        {"childrenIds", getChildIds(n->id)},
        {"localTransform", {
            {"location", vec3ToJson(n->localTransform.location)},
            {"rotationDeg", vec3ToJson(n->localTransform.rotation.toEulerDegXYZ())},
            {"rotationQuat", quatToJson(n->localTransform.rotation)},
            {"scale", vec3ToJson(n->localTransform.scale)}
        }},
        {"worldMatrix", world.m},
        {"flags", flagsToJson(n->flags)},
        {"effectiveFlags", flagsToJson(eff)},
        {"meshDataId", n->meshDataId.has_value() ? nlohmann::json(*n->meshDataId) : nlohmann::json(nullptr)},
        {"modifiers", nlohmann::json::array()},
        {"materials", nlohmann::json::array()},
        {"keyframes", nlohmann::json::array()},
        {"metadata", n->metadata}
    };
}

} // namespace animpro::scene
