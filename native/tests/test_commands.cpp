#include "test_helpers.hpp"

#include "animpro/scene/command_dispatcher.hpp"

#include <filesystem>
#include <string>
#include <vector>

using namespace animpro::scene;

TEST_CASE("envelope_validation_and_malformed_json") {
    Scene s;
    CHECK(executeCommandJson(s, "not json").code == ErrorCode::INVALID_ARGUMENT);
    CHECK(executeCommandJson(s, R"({})").code == ErrorCode::INVALID_ARGUMENT);
    CHECK(executeCommandJson(s, R"({"commandId":"","tool":"clear_scene","arguments":{}})").code == ErrorCode::INVALID_ARGUMENT);
    CHECK(executeCommandJson(s, R"({"commandId":"c1","tool":"clear_scene","arguments":{},"extra":1})").code == ErrorCode::INVALID_ARGUMENT);
    CHECK(executeCommandJson(s, R"({"commandId":"c1","source":"hacked","tool":"clear_scene","arguments":{}})").code == ErrorCode::INVALID_ARGUMENT);
    CHECK(executeCommandJson(s, R"({"commandId":"c1","tool":"clear_scene","arguments":[]})").code == ErrorCode::INVALID_ARGUMENT);
}

TEST_CASE("all_10_m1_tools_happy_and_error_paths") {
    Scene s;
    const auto outDir = std::filesystem::temp_directory_path() / "animpro_cmd_export_test";
    std::filesystem::create_directories(outDir);
    s.setExportDir(outDir.string());

    // 1. clear_scene
    REQUIRE(executeCommandJson(s, R"({"commandId":"1","tool":"clear_scene","arguments":{"keepDefaults":true}})").ok);
    // 2. get_scene_summary
    auto sum = executeCommandJson(s, R"({"commandId":"2","tool":"get_scene_summary","arguments":{"maxObjects":50,"includeKeyframes":true,"includeMaterials":true}})");
    REQUIRE(sum.ok);
    CHECK(sum.data["objectCount"].get<int>() == 2);

    // 3. create_collection
    auto col = executeCommandJson(s, R"({"commandId":"3","tool":"create_collection","arguments":{"name":"Actors"}})");
    REQUIRE(col.ok);

    // Seed mesh node directly for M1 tests
    const std::string boxId = s.createNode(makeNode("box_1", "Box", ObjectType::Mesh, Scene::kRootCollectionId, std::nullopt, "mesh_1")).data["objectId"].get<std::string>();

    // 4. get_object_details
    REQUIRE(executeCommandJson(s, R"({"commandId":"4","tool":"get_object_details","arguments":{"objectId":"box_1"}})").ok);
    CHECK(executeCommandJson(s, R"({"commandId":"4b","tool":"get_object_details","arguments":{"objectId":"missing"}})").code == ErrorCode::NOT_FOUND);

    // 5. set_transform (+ tiny scale clamp warning)
    auto tf = executeCommandJson(s, R"({"commandId":"5","tool":"set_transform","arguments":{"objectId":"box_1","location":[1,2,3],"scale":[0.0,1.0,1.0]}})");
    REQUIRE(tf.ok);
    CHECK_FALSE(tf.warnings.empty());

    // 6. set_object_flags
    REQUIRE(executeCommandJson(s, R"({"commandId":"6","tool":"set_object_flags","arguments":{"objectId":"box_1","name":"HeroBox","wireframe":true}})").ok);

    // 7. duplicate_object
    auto dup = executeCommandJson(s, R"({"commandId":"7","tool":"duplicate_object","arguments":{"objectId":"box_1","linkedMesh":true}})");
    REQUIRE(dup.ok);
    const std::string dupId = dup.data["objectId"].get<std::string>();

    // 8. reparent_object (null unparent + empty string rejected)
    CHECK(executeCommandJson(s, R"({"commandId":"8a","tool":"reparent_object","arguments":{"objectId":"box_1","parentId":""}})").code == ErrorCode::INVALID_ARGUMENT);
    REQUIRE(executeCommandJson(s, std::string(R"({"commandId":"8b","tool":"reparent_object","arguments":{"objectId":")") + dupId + R"(","parentId":"box_1"}})").ok);
    CHECK(executeCommandJson(s, std::string(R"({"commandId":"8c","tool":"reparent_object","arguments":{"objectId":"box_1","parentId":")") + dupId + R"("}})").code == ErrorCode::PARENT_CYCLE);
    REQUIRE(executeCommandJson(s, std::string(R"({"commandId":"8d","tool":"reparent_object","arguments":{"objectId":")") + dupId + R"(","parentId":null}})").ok);

    // 9. save_or_export (apro ok, traversal rejected, glb UNSUPPORTED_TOOL)
    auto saved = executeCommandJson(s, R"({"commandId":"9a","tool":"save_or_export","arguments":{"format":"apro","filename":"test_out.apro"}})");
    REQUIRE(saved.ok);
    CHECK(executeCommandJson(s, R"({"commandId":"9b","tool":"save_or_export","arguments":{"format":"apro","filename":"../escape.apro"}})").code == ErrorCode::INVALID_ARGUMENT);
    for (const char* fmt : {"glb", "gltf", "obj", "stl"}) {
        const std::string cmd = std::string(R"({"commandId":"9c","tool":"save_or_export","arguments":{"format":")") + fmt + R"("}})";
        CHECK(executeCommandJson(s, cmd).code == ErrorCode::UNSUPPORTED_TOOL);
    }

    // 10. delete_object
    REQUIRE(executeCommandJson(s, std::string(R"({"commandId":"10","tool":"delete_object","arguments":{"objectId":")") + boxId + R"(","deleteChildren":false}})").ok);
    std::filesystem::remove_all(outDir);
}

TEST_CASE("all_22_deferred_tools_return_unsupported") {
    Scene s;
    const std::vector<std::string> deferred{
        "get_viewport_snapshot", "add_primitive", "add_curve",
        "edit_mesh_op", "add_modifier", "update_modifier",
        "create_or_update_material", "assign_material", "unwrap_uv",
        "add_or_update_light", "set_world", "add_or_update_camera",
        "create_armature", "add_constraint", "set_timeline",
        "set_keyframe", "delete_keyframes", "configure_physics",
        "bake_physics", "load_template", "render_scene", "undo_last"
    };
    CHECK(deferred.size() == 22);
    for (const auto& tool : deferred) {
        const std::string cmd = R"({"commandId":"d1","tool":")" + tool + R"(","arguments":{}})";
        const auto res = executeCommandJson(s, cmd);
        CHECK_FALSE(res.ok);
        CHECK(res.code == ErrorCode::UNSUPPORTED_TOOL);
    }
}

TEST_CASE("unknown_tool_rejected") {
    Scene s;
    const auto res = executeCommandJson(s, R"({"commandId":"u1","tool":"run_python","arguments":{}})");
    CHECK_FALSE(res.ok);
    CHECK(res.code == ErrorCode::UNSUPPORTED_TOOL);
}

TEST_CASE("m1_command_hardening_regressions") {
    Scene s;
    const auto outDir = std::filesystem::temp_directory_path() / "animpro_cmd_hardening_test";
    std::filesystem::create_directories(outDir);
    s.setExportDir(outDir.string());

    // Embedded NUL byte rejected instead of truncating at '\0'
    std::string nulCmd = R"({"commandId":"n1","tool":"get_scene_summary","arguments":{}})";
    nulCmd.push_back('\0');
    nulCmd += "GARBAGE";
    auto nulRes = executeCommandJson(s, nulCmd);
    CHECK_FALSE(nulRes.ok);
    CHECK(nulRes.code == ErrorCode::INVALID_ARGUMENT);

    // get_scene_summary.maxObjects strict integer + bounds (no clamping, no 32-bit wrap)
    for (const char* badMax : {
             "0", "-5", "201", "4294967297", "18446744073709551615", "1.5", R"("10")", "true"}) {
        const std::string cmd =
            std::string(R"({"commandId":"m1","tool":"get_scene_summary","arguments":{"maxObjects":)") +
            badMax + "}}";
        const auto res = executeCommandJson(s, cmd);
        CHECK_FALSE(res.ok);
        CHECK(res.code == ErrorCode::INVALID_ARGUMENT);
    }
    CHECK(executeCommandJson(s, R"({"commandId":"m_ok1","tool":"get_scene_summary","arguments":{"maxObjects":1}})").ok);
    CHECK(executeCommandJson(s, R"({"commandId":"m_ok2","tool":"get_scene_summary","arguments":{"maxObjects":200}})").ok);

    // save_or_export.convertYUpToZUp must be boolean regardless of format
    auto badConvApro = executeCommandJson(
        s, R"({"commandId":"cv1","tool":"save_or_export","arguments":{"format":"apro","filename":"should_not_exist.apro","convertYUpToZUp":"banana"}})");
    CHECK_FALSE(badConvApro.ok);
    CHECK(badConvApro.code == ErrorCode::INVALID_ARGUMENT);
    CHECK_FALSE(std::filesystem::exists(outDir / "should_not_exist.apro"));

    auto badConvGlb = executeCommandJson(
        s, R"({"commandId":"cv2","tool":"save_or_export","arguments":{"format":"glb","convertYUpToZUp":"yes"}})");
    CHECK_FALSE(badConvGlb.ok);
    CHECK(badConvGlb.code == ErrorCode::INVALID_ARGUMENT);

    // create_collection.parentCollectionId: null rejected (matches ToolCatalog & AGENTS.md)
    auto badColNull = executeCommandJson(
        s, R"({"commandId":"cpn","tool":"create_collection","arguments":{"name":"SubCol","parentCollectionId":null}})");
    CHECK_FALSE(badColNull.ok);
    CHECK(badColNull.code == ErrorCode::INVALID_ARGUMENT);

    std::filesystem::remove_all(outDir);
}
