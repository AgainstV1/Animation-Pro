#include "test_helpers.hpp"

#include "animpro/scene/naming.hpp"
#include "animpro/scene/scene.hpp"

#include <algorithm>

using namespace animpro::scene;
using namespace animpro::math;

TEST_CASE("collection_and_hierarchy_world_matrix") {
    Scene s;
    auto colRes = s.createCollection("Props", Scene::kRootCollectionId);
    REQUIRE(colRes.ok);
    const std::string colId = colRes.data["collectionId"].get<std::string>();

    CreateNodeDesc parent{};
    parent.name = "Parent";
    parent.type = ObjectType::Empty;
    parent.collectionId = colId;
    parent.localTransform.location = {2.0f, 0.0f, 0.0f};
    auto pRes = s.createNode(parent);
    REQUIRE(pRes.ok);
    const std::string pId = pRes.data["objectId"].get<std::string>();

    CreateNodeDesc child{};
    child.name = "Child";
    child.type = ObjectType::Mesh;
    child.collectionId = colId;
    child.parentId = pId;
    child.localTransform.location = {0.0f, 3.0f, 0.0f};
    auto cRes = s.createNode(child);
    REQUIRE(cRes.ok);
    const std::string cId = cRes.data["objectId"].get<std::string>();

    const Vec3 worldPos = s.getWorldMatrix(cId).transformPoint(Vec3::zero());
    CHECK(worldPos.approxEq({2.0f, 3.0f, 0.0f}, 1e-4f));
}

TEST_CASE("parent_cycle_rejection") {
    Scene s;
    auto a = s.createNode(makeNode("obj_a", "A", ObjectType::Empty)).data["objectId"].get<std::string>();
    auto b = s.createNode(makeNode("obj_b", "B", ObjectType::Empty, Scene::kRootCollectionId, a)).data["objectId"].get<std::string>();
    auto c = s.createNode(makeNode("obj_c", "C", ObjectType::Empty, Scene::kRootCollectionId, b)).data["objectId"].get<std::string>();

    // Self-parent
    CHECK(s.reparentObject(a, a).code == ErrorCode::PARENT_CYCLE);
    // 2-node cycle
    CHECK(s.reparentObject(a, b).code == ErrorCode::PARENT_CYCLE);
    // 3-node cycle
    CHECK(s.reparentObject(a, c).code == ErrorCode::PARENT_CYCLE);

    // Hierarchy untouched
    CHECK_FALSE(s.findNode(a)->parentId.has_value());
    CHECK(*s.findNode(b)->parentId == a);
    CHECK(*s.findNode(c)->parentId == b);
}

TEST_CASE("reparent_keep_world_transform_and_shear_warning") {
    Scene s;
    CreateNodeDesc pDesc{};
    pDesc.name = "ScaledParent";
    pDesc.type = ObjectType::Empty;
    pDesc.localTransform.location = {1.0f, 0.0f, 0.0f};
    pDesc.localTransform.scale = {2.0f, 1.0f, 1.0f};
    const std::string pId = s.createNode(pDesc).data["objectId"].get<std::string>();

    CreateNodeDesc cDesc{};
    cDesc.name = "RotatedChild";
    cDesc.type = ObjectType::Mesh;
    cDesc.localTransform.location = {5.0f, 2.0f, 0.0f};
    cDesc.localTransform.rotation = Quat::fromAxisAngle(Vec3::unitZ(), degToRad(45.0f));
    const std::string cId = s.createNode(cDesc).data["objectId"].get<std::string>();

    // Reparenting under non-uniformly scaled parent with rotated child warns SHEAR_DROPPED
    auto rep = s.reparentObject(cId, pId, true);
    REQUIRE(rep.ok);
    const bool hasShearWarn = std::any_of(rep.warnings.begin(), rep.warnings.end(),
        [](const std::string& w) { return w.find("SHEAR_DROPPED") != std::string::npos; });
    CHECK(hasShearWarn);

    // Standard unparent keeps exact world location
    CreateNodeDesc cleanP{};
    cleanP.name = "CleanParent";
    cleanP.localTransform.location = {3.0f, 4.0f, -1.0f};
    const std::string cpId = s.createNode(cleanP).data["objectId"].get<std::string>();

    CreateNodeDesc cleanC{};
    cleanC.name = "CleanChild";
    cleanC.parentId = cpId;
    cleanC.localTransform.location = {0.0f, 1.0f, 2.0f};
    const std::string ccId = s.createNode(cleanC).data["objectId"].get<std::string>();
    const Vec3 beforeWorld = s.getWorldMatrix(ccId).transformPoint(Vec3::zero());

    REQUIRE(s.reparentObject(ccId, std::nullopt, true).ok);
    const Vec3 afterWorld = s.getWorldMatrix(ccId).transformPoint(Vec3::zero());
    CHECK(beforeWorld.approxEq(afterWorld, 1e-4f));
}

TEST_CASE("naming_collision_dot_001_and_path_traversal") {
    Scene s;
    const std::string id1 = s.createNode(makeNode(std::nullopt, "Cube", ObjectType::Mesh)).data["objectId"].get<std::string>();
    const std::string id2 = s.createNode(makeNode(std::nullopt, "Cube", ObjectType::Mesh)).data["objectId"].get<std::string>();
    const std::string id3 = s.createNode(makeNode(std::nullopt, "Cube.001", ObjectType::Mesh)).data["objectId"].get<std::string>();

    CHECK(s.findNode(id1)->name == "Cube");
    CHECK(s.findNode(id2)->name == "Cube.001");
    CHECK(s.findNode(id3)->name == "Cube.002");

    // Renaming to self keeps same name
    auto selfRename = s.setObjectFlags(id2, FlagsUpdate{"Cube.001", std::nullopt, std::nullopt, std::nullopt, std::nullopt});
    REQUIRE(selfRename.ok);
    CHECK(selfRename.data["name"].get<std::string>() == "Cube.001");

    // Empty / whitespace name rejected
    CHECK(s.setObjectFlags(id1, FlagsUpdate{"   ", std::nullopt, std::nullopt, std::nullopt, std::nullopt}).code == ErrorCode::INVALID_ARGUMENT);

    // Path traversal guard
    CHECK(sanitizeExportFilename("my_scene-01.apro"));
    CHECK_FALSE(sanitizeExportFilename("../evil.apro"));
    CHECK_FALSE(sanitizeExportFilename("/etc/passwd"));
    CHECK_FALSE(sanitizeExportFilename("dir\\file.apro"));
    CHECK_FALSE(sanitizeExportFilename("scene%2e%2e.apro"));
    CHECK_FALSE(sanitizeExportFilename("C:scene.apro"));
    CHECK_FALSE(sanitizeExportFilename(".hidden"));
    CHECK_FALSE(sanitizeExportFilename(""));
}

TEST_CASE("flags_and_collection_cascade") {
    Scene s;
    const std::string colId = s.createCollection("HiddenCol", Scene::kRootCollectionId).data["collectionId"].get<std::string>();
    s.setCollectionFlags(colId, NodeFlags{false, true, false, true});

    const std::string nId = s.createNode(makeNode(std::nullopt, "Child", ObjectType::Mesh, colId)).data["objectId"].get<std::string>();
    const NodeFlags eff = s.getEffectiveFlags(nId);
    CHECK_FALSE(eff.visible);
    CHECK(eff.locked);
    CHECK_FALSE(eff.renderable);
    CHECK(eff.wireframe);
}

TEST_CASE("search_filter_selection_duplicate_and_delete") {
    Scene s;
    s.clear(false);
    const std::string cam1 = s.createNode(makeNode("cam1", "MainCam", ObjectType::Camera)).data["objectId"].get<std::string>();
    const std::string box = s.createNode(makeNode("box1", "HeroBox", ObjectType::Mesh, Scene::kRootCollectionId, std::nullopt, "mesh_0001")).data["objectId"].get<std::string>();

    CHECK(s.queryNodes("hero", ObjectType::Mesh).size() == 1);
    CHECK(s.queryNodes("HERO", ObjectType::Light).empty());

    REQUIRE(s.selectSingle(box).ok);
    CHECK(s.selectedIds().size() == 1);
    CHECK(*s.activeObjectId() == box);
    CHECK(s.setSelection({"missing"}).code == ErrorCode::NOT_FOUND);

    // Shallow duplicate shares meshDataId
    auto dupShallow = s.duplicateObject(box, DuplicateOptions{true, std::nullopt, std::nullopt});
    REQUIRE(dupShallow.ok);
    CHECK(dupShallow.data["meshDataId"].get<std::string>() == "mesh_0001");

    // Deep duplicate gets distinct meshDataId
    auto dupDeep = s.duplicateObject(box, DuplicateOptions{false, Vec3{1, 2, 3}, std::nullopt});
    REQUIRE(dupDeep.ok);
    CHECK(dupDeep.data["meshDataId"].get<std::string>() != "mesh_0001");

    // Deleting sole active camera emits NO_ACTIVE_CAMERA warning
    auto delCam = s.deleteObject(cam1, false);
    REQUIRE(delCam.ok);
    CHECK_FALSE(s.activeCameraId().has_value());
    const bool hasNoCam = std::any_of(delCam.warnings.begin(), delCam.warnings.end(),
        [](const std::string& w) { return w.find("NO_ACTIVE_CAMERA") != std::string::npos; });
    CHECK(hasNoCam);
}

TEST_CASE("collision_naming_caps_at_64_bytes_and_preserves_utf8") {
    Scene s;
    const std::string longName(64, 'X');
    REQUIRE(s.createNode(makeNode("obj_long", longName, ObjectType::Mesh)).ok);

    auto dup = s.duplicateObject("obj_long");
    REQUIRE(dup.ok);
    const std::string dupId = dup.data["objectId"].get<std::string>();
    const std::string dupName = dup.data["name"].get<std::string>();
    CHECK(dupName.size() == 64);
    CHECK(dupName == std::string(60, 'X') + ".001");

    // Generated name must pass set_object_flags validation without error
    auto renameRes = s.setObjectFlags(dupId, FlagsUpdate{dupName, std::nullopt, std::nullopt, std::nullopt, std::nullopt});
    REQUIRE(renameRes.ok);
    CHECK(renameRes.data["name"].get<std::string>() == dupName);

    // UTF-8 multi-byte boundary safety: 32 x "é" (0xC3 0xA9, 64 bytes)
    std::string utf8Name;
    for (int i = 0; i < 32; ++i) utf8Name += "\xC3\xA9";
    REQUIRE(utf8Name.size() == 64);
    const std::string u = makeUniqueName(utf8Name, {utf8Name});
    CHECK(u.size() <= 64);
    CHECK(u.substr(u.size() - 4) == ".001");
    // Must not leave a dangling UTF-8 lead byte before ".001"
    CHECK((static_cast<unsigned char>(u[u.size() - 5]) & 0xC0) != 0xC0);
}
