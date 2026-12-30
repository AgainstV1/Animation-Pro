#include <doctest/doctest.h>

#include "animpro/animpro_engine_c.h"

#include <nlohmann/json.hpp>

#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <limits>
#include <string>
#include <sys/wait.h>

static int runCmd(const std::string& cmd) {
    const int status = std::system(cmd.c_str());
    if (status == -1) return -1;
    return WIFEXITED(status) ? WEXITSTATUS(status) : -1;
}

TEST_CASE("c_abi_lifecycle_and_null_safety") {
    animpro_destroy(nullptr);
    animpro_free_string(nullptr);

    const char* nullEng = animpro_execute_command(nullptr, "{}");
    REQUIRE(nullEng != nullptr);
    const auto jNullEng = nlohmann::json::parse(nullEng);
    CHECK_FALSE(jNullEng["ok"].get<bool>());
    CHECK(jNullEng["code"].get<std::string>() == "INVALID_ARGUMENT");
    animpro_free_string(nullEng);

    const char* nullSnap = animpro_get_snapshot_json(nullptr, 10, 0, 0);
    REQUIRE(nullSnap != nullptr);
    CHECK_FALSE(nlohmann::json::parse(nullSnap)["ok"].get<bool>());
    animpro_free_string(nullSnap);

    AnimProEngine* e = animpro_create();
    REQUIRE(e != nullptr);

    const char* nullCmd = animpro_execute_command(e, nullptr);
    REQUIRE(nullCmd != nullptr);
    CHECK(nlohmann::json::parse(nullCmd)["code"].get<std::string>() == "INVALID_ARGUMENT");
    animpro_free_string(nullCmd);

    const char* sum = animpro_execute_command(
        e, R"({"commandId":"c1","tool":"get_scene_summary","arguments":{}})");
    REQUIRE(sum != nullptr);
    const auto jSum = nlohmann::json::parse(sum);
    CHECK(jSum["ok"].get<bool>());
    animpro_free_string(sum);

    const char* snap = animpro_get_snapshot_json(e, 50, 0, 0);
    REQUIRE(snap != nullptr);
    CHECK(nlohmann::json::parse(snap)["objectCount"].get<int>() == 2);
    animpro_free_string(snap);

    CHECK(animpro_set_frame(nullptr, 1.0) == -1);
    CHECK(animpro_set_frame(e, std::numeric_limits<double>::quiet_NaN()) == -1);
    CHECK(animpro_set_frame(e, std::numeric_limits<double>::infinity()) == -1);
    CHECK(animpro_set_frame(e, 24.0) == 0);

    uint8_t dummy[16] = {};
    CHECK(animpro_render_frame_rgba8(nullptr, 2, 2, 1, 1, 0, 0, 0, dummy, nullptr, nullptr, nullptr) == -1);
    CHECK(animpro_render_frame_rgba8(e, 2, 2, 1, 1, 0, 0, 0, dummy, nullptr, nullptr, nullptr) == -2);

    animpro_destroy(e);
}

TEST_CASE("cli_e2e_json_and_jsonl_modes") {
    const std::string cli = ANIMPRO_CLI_PATH;
    const std::string fixtureApro = std::string(ANIMPRO_TEST_FIXTURES_DIR) + "/basic_scene.apro";
    const std::string fixtureJsonl = std::string(ANIMPRO_TEST_FIXTURES_DIR) + "/m1_smoke.jsonl";
    const auto tmpDir = std::filesystem::temp_directory_path() / "animpro_cli_test";
    std::filesystem::create_directories(tmpDir);

    const std::string outApro = (tmpDir / "out.apro").string();
    const std::string jsonBatch = (tmpDir / "batch.json").string();
    const std::string unsupportedBatch = (tmpDir / "unsupported.jsonl").string();

    // JSONL batch succeeds (exit 0)
    CHECK(runCmd("\"" + cli + "\" --in \"" + fixtureApro + "\" --commands \"" + fixtureJsonl + "\" --out \"" + outApro + "\" >/dev/null 2>&1") == 0);
    CHECK(std::filesystem::exists(outApro));

    // JSON array batch succeeds (exit 0)
    {
        std::ofstream out(jsonBatch);
        out << R"([{"commandId":"j1","tool":"get_scene_summary","arguments":{}}])";
    }
    CHECK(runCmd("\"" + cli + "\" --in \"" + outApro + "\" --commands \"" + jsonBatch + "\" >/dev/null 2>&1") == 0);

    // Deferred tool returns exit 1
    {
        std::ofstream out(unsupportedBatch);
        out << R"({"commandId":"u1","tool":"add_primitive","arguments":{"primitive":"cube"}})" << "\n";
    }
    CHECK(runCmd("\"" + cli + "\" --commands \"" + unsupportedBatch + "\" >/dev/null 2>&1") == 1);

    // Pretty-printed single JSON object in .json succeeds (exit 0)
    const std::string singleObjJson = (tmpDir / "single.json").string();
    {
        std::ofstream out(singleObjJson);
        out << "{\n  \"commandId\": \"s1\",\n  \"source\": \"manual\",\n  \"tool\": \"get_scene_summary\",\n  \"arguments\": {}\n}\n";
    }
    CHECK(runCmd("\"" + cli + "\" --in \"" + outApro + "\" --commands \"" + singleObjJson + "\" >/dev/null 2>&1") == 0);

    // JSONL line with embedded NUL byte fails cleanly (exit 1)
    const std::string nulJsonl = (tmpDir / "nul.jsonl").string();
    {
        std::ofstream out(nulJsonl, std::ios::binary);
        std::string line = R"({"commandId":"n1","tool":"get_scene_summary","arguments":{}})";
        line.push_back('\0');
        line += "GARBAGE\n";
        out.write(line.data(), static_cast<std::streamsize>(line.size()));
    }
    CHECK(runCmd("\"" + cli + "\" --commands \"" + nulJsonl + "\" >/dev/null 2>&1") == 1);

    // JSON array with embedded NUL byte fails cleanly (exit 2)
    const std::string nulArrJson = (tmpDir / "nul_arr.json").string();
    {
        std::ofstream out(nulArrJson, std::ios::binary);
        std::string payload = R"([{"commandId":"n2","tool":"get_scene_summary","arguments":{}}])";
        payload.push_back('\0');
        payload += "GARBAGE";
        out.write(payload.data(), static_cast<std::streamsize>(payload.size()));
    }
    CHECK(runCmd("\"" + cli + "\" --commands \"" + nulArrJson + "\" >/dev/null 2>&1") == 2);

    // Missing --in and deferred CLI flag return exit 2
    CHECK(runCmd("\"" + cli + "\" --in \"/nonexistent.apro\" --summary >/dev/null 2>&1") == 2);
    CHECK(runCmd("\"" + cli + "\" --export-glb out.glb >/dev/null 2>&1") == 2);

    std::filesystem::remove_all(tmpDir);
}
