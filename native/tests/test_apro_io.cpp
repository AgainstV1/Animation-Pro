#include "test_helpers.hpp"

#include "animpro/scene/scene.hpp"

#include <filesystem>
#include <fstream>
#include <string>

using namespace animpro::scene;
using namespace animpro::math;

namespace fs = std::filesystem;

static fs::path tempDir() {
    fs::path d = fs::temp_directory_path() / "animpro_apro_io_tests";
    fs::create_directories(d);
    return d;
}

TEST_CASE("apro_atomic_round_trip") {
    const fs::path target = tempDir() / "round_trip.apro";
    fs::remove(target);
    fs::remove(target.string() + ".tmp");

    Scene src;
    const std::string colId = src.createCollection("Set", Scene::kRootCollectionId).data["collectionId"].get<std::string>();
    CreateNodeDesc box{};
    box.explicitId = "obj_box";
    box.name = "Box";
    box.type = ObjectType::Mesh;
    box.collectionId = colId;
    box.localTransform.location = {1.25f, 2.5f, -3.75f};
    box.localTransform.rotation = Quat::fromEulerDegXYZ({10.0f, 20.0f, 30.0f});
    box.localTransform.scale = {2.0f, 1.0f, 0.5f};
    box.meshDataId = "mesh_9001";
    box.metadata["tag"] = "hero";
    REQUIRE(src.createNode(box).ok);
    REQUIRE(src.selectSingle("obj_box").ok);
    src.setFrame(42.5);
    src.setFps(30.0);

    REQUIRE(src.saveAproAtomic(target.string()).ok);
    CHECK_FALSE(fs::exists(target.string() + ".tmp"));

    Scene dst;
    REQUIRE(dst.loadApro(target.string()).ok);
    CHECK(dst.collections().size() == src.collections().size());
    CHECK(dst.nodes().size() == src.nodes().size());
    CHECK(dst.currentFrame() == doctest::Approx(42.5));
    CHECK(dst.fps() == doctest::Approx(30.0));
    CHECK(dst.activeObjectId().value_or("") == "obj_box");

    const SceneNode* loadedBox = dst.findNode("obj_box");
    REQUIRE(loadedBox != nullptr);
    CHECK(loadedBox->localTransform.location.approxEq(box.localTransform.location));
    CHECK(loadedBox->localTransform.rotation.approxEq(box.localTransform.rotation, 1e-4f));
    CHECK(loadedBox->meshDataId.value_or("") == "mesh_9001");
    CHECK(loadedBox->metadata.at("tag") == "hero");

    fs::remove(target);
}

TEST_CASE("apro_corrupt_file_protection") {
    Scene active;
    REQUIRE(active.createNode(makeNode("obj_keep", "KeepMe", ObjectType::Mesh)).ok);
    const std::string beforeJson = active.toAproJson().dump();

    const fs::path bad = tempDir() / "bad.apro";

    auto expectRejectedAndUnchanged = [&](const std::string& bytes) {
        {
            std::ofstream out(bad, std::ios::binary | std::ios::trunc);
            out.write(bytes.data(), static_cast<std::streamsize>(bytes.size()));
        }
        CHECK_FALSE(active.loadApro(bad.string()).ok);
        CHECK(active.toAproJson().dump() == beforeJson);
    };

    // Truncated JSON
    expectRejectedAndUnchanged("{\"format\":\"apro\",\"schemaVers");
    // Invalid UTF-8 byte sequence
    expectRejectedAndUnchanged(std::string("{\"bad\": \"\xff\xfe\"}"));
    // Wrong format
    expectRejectedAndUnchanged(R"({"format":"blender","schemaVersion":1,"coordinateSystem":"+Y_up","collections":[{"id":"col_scene","name":"S"}],"nodes":[]})");
    // Unsupported schemaVersion
    expectRejectedAndUnchanged(R"({"format":"apro","schemaVersion":99,"coordinateSystem":"+Y_up","collections":[{"id":"col_scene","name":"S"}],"nodes":[]})");
    // Parent cycle in file
    expectRejectedAndUnchanged(R"({"format":"apro","schemaVersion":1,"coordinateSystem":"+Y_up","collections":[{"id":"col_scene","name":"S"}],"nodes":[{"id":"a","name":"A","type":"empty","collectionId":"col_scene","parentId":"b","localTransform":{"location":[0,0,0],"rotation":[0,0,0,1],"scale":[1,1,1]}},{"id":"b","name":"B","type":"empty","collectionId":"col_scene","parentId":"a","localTransform":{"location":[0,0,0],"rotation":[0,0,0,1],"scale":[1,1,1]}}]})");

    fs::remove(bad);
}

TEST_CASE("apro_atomic_failure_preserves_existing") {
    const fs::path target = tempDir() / "preserve.apro";
    fs::remove(target);

    Scene original;
    REQUIRE(original.createNode(makeNode("obj_orig", "Original", ObjectType::Mesh)).ok);
    REQUIRE(original.saveAproAtomic(target.string()).ok);
    const std::string originalJson = original.toAproJson().dump();

    Scene modified;
    REQUIRE(modified.createNode(makeNode("obj_new", "Modified", ObjectType::Mesh)).ok);
    AproSaveFaultHook hook{};
    hook.beforeRename = [](const std::string&) { return false; };

    auto res = modified.saveAproAtomic(target.string(), hook);
    CHECK_FALSE(res.ok);
    CHECK(res.code == ErrorCode::IO_ERROR);
    CHECK_FALSE(fs::exists(target.string() + ".tmp"));

    Scene reloaded;
    REQUIRE(reloaded.loadApro(target.string()).ok);
    CHECK(reloaded.toAproJson().dump() == originalJson);

    fs::remove(target);
}

TEST_CASE("apro_embedded_nul_and_metadata_validation") {
    Scene base;
    REQUIRE(base.createNode(makeNode("obj_a", "A", ObjectType::Mesh)).ok);
    REQUIRE(base.createNode(makeNode("obj_b", "B", ObjectType::Mesh)).ok);
    const std::string validJson = base.toAproJson().dump();
    const fs::path target = tempDir() / "meta_test.apro";

    auto writeRaw = [&](const std::string& bytes) {
        std::ofstream out(target, std::ios::binary | std::ios::trunc);
        out.write(bytes.data(), static_cast<std::streamsize>(bytes.size()));
    };

    // Embedded NUL byte (lone trailing '\0' and '\0' + garbage)
    {
        Scene dst;
        std::string withNul = validJson;
        withNul.push_back('\0');
        writeRaw(withNul);
        CHECK_FALSE(dst.loadApro(target.string()).ok);

        withNul += "GARBAGE";
        writeRaw(withNul);
        CHECK_FALSE(dst.loadApro(target.string()).ok);
    }

    // Invalid startFrame / endFrame / nextId / nextMeshId
    auto checkInvalidMeta = [&](auto mutate) {
        nlohmann::json j = base.toAproJson();
        mutate(j);
        writeRaw(j.dump());
        Scene dst;
        const auto res = dst.loadApro(target.string());
        CHECK_FALSE(res.ok);
        CHECK(res.code == ErrorCode::INVALID_ARGUMENT);
    };
    checkInvalidMeta([](nlohmann::json& j) { j["startFrame"] = 240; j["endFrame"] = 10; });
    checkInvalidMeta([](nlohmann::json& j) { j["startFrame"] = -100; });
    checkInvalidMeta([](nlohmann::json& j) { j["startFrame"] = 50; j["endFrame"] = 50; });
    checkInvalidMeta([](nlohmann::json& j) { j["startFrame"] = "bad"; });
    checkInvalidMeta([](nlohmann::json& j) { j["endFrame"] = 0; });
    checkInvalidMeta([](nlohmann::json& j) { j["nextId"] = -5; });
    checkInvalidMeta([](nlohmann::json& j) { j["nextId"] = 0; });
    checkInvalidMeta([](nlohmann::json& j) { j["nextMeshId"] = 0; });

    // Duplicate selectedIds are deduplicated while preserving order
    {
        nlohmann::json j = base.toAproJson();
        j["selectedIds"] = nlohmann::json::array({"obj_b", "obj_a", "obj_b", "obj_a"});
        writeRaw(j.dump());
        Scene dst;
        REQUIRE(dst.loadApro(target.string()).ok);
        REQUIRE(dst.selectedIds().size() == 2);
        CHECK(dst.selectedIds()[0] == "obj_b");
        CHECK(dst.selectedIds()[1] == "obj_a");
    }

    fs::remove(target);
}
