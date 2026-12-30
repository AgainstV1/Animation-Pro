#include "animpro/scene/command_dispatcher.hpp"
#include "animpro/scene/scene.hpp"

#include <nlohmann/json.hpp>

#include <filesystem>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include <vector>

static void printUsage() {
    std::cerr << "Usage: animpro_cli [--commands <file.jsonl|file.json>] [--in <scene.apro>] "
                 "[--out <scene.apro>] [--summary]\n";
}

static bool hasJsonlExtension(const std::string& path) {
    const auto ext = std::filesystem::path(path).extension().string();
    return ext == ".jsonl" || ext == ".ndjson";
}

static bool isDeferredFlag(const std::string& arg, const char*& milestoneOut) {
    if (arg == "--export-glb" || arg == "--export-obj" || arg == "--export-stl") {
        milestoneOut = "M2";
        return true;
    }
    if (arg == "--render" || arg == "--width" || arg == "--height" ||
        arg == "--samples" || arg == "--bounces" || arg == "--frame" ||
        arg == "--transparent" || arg == "--denoise" || arg == "--tonemap") {
        milestoneOut = "M4";
        return true;
    }
    return false;
}

int main(int argc, char** argv) {
    std::string commandsPath;
    std::string inPath;
    std::string outPath;
    bool printSummary = false;

    for (int i = 1; i < argc; ++i) {
        const std::string arg = argv[i];
        const char* milestone = nullptr;
        if (isDeferredFlag(arg, milestone)) {
            std::cerr << "Error: Option '" << arg << "' is scheduled for milestone " << milestone << "\n";
            return 2;
        }
        if (arg == "--commands" && i + 1 < argc) {
            commandsPath = argv[++i];
        } else if (arg == "--in" && i + 1 < argc) {
            inPath = argv[++i];
        } else if (arg == "--out" && i + 1 < argc) {
            outPath = argv[++i];
        } else if (arg == "--summary") {
            printSummary = true;
        } else if (arg == "--help" || arg == "-h") {
            printUsage();
            return 0;
        } else {
            std::cerr << "Error: Unknown or incomplete option '" << arg << "'\n";
            printUsage();
            return 2;
        }
    }

    if (commandsPath.empty() && !(printSummary && !inPath.empty())) {
        std::cerr << "Error: --commands is required (or pass --in <scene.apro> --summary)\n";
        printUsage();
        return 2;
    }

    animpro::scene::Scene scene;
    if (!outPath.empty()) {
        const std::filesystem::path p(outPath);
        if (p.has_parent_path()) scene.setExportDir(p.parent_path().string());
    }

    if (!inPath.empty()) {
        const auto loadRes = scene.loadApro(inPath);
        if (!loadRes.ok) {
            std::cerr << "Error loading --in '" << inPath << "': " << loadRes.message << "\n";
            return 2;
        }
    }

    bool anyCommandFailed = false;

    if (!commandsPath.empty()) {
        std::ifstream in(commandsPath, std::ios::binary);
        if (!in.is_open()) {
            std::cerr << "Error: Cannot open --commands file '" << commandsPath << "'\n";
            return 2;
        }
        std::ostringstream ss;
        ss << in.rdbuf();
        const std::string content = ss.str();

        bool jsonlMode = hasJsonlExtension(commandsPath);
        bool handledSingleObject = false;
        if (!jsonlMode) {
            const auto firstNonWs = content.find_first_not_of(" \t\r\n");
            if (firstNonWs != std::string::npos && content[firstNonWs] == '{') {
                if (content.find('\0') == std::string::npos) {
                    const nlohmann::json single =
                        nlohmann::json::parse(content.begin(), content.end(), nullptr, /*allow_exceptions=*/false);
                    if (!single.is_discarded() && single.is_object()) {
                        const auto res = animpro::scene::executeCommandJson(scene, content);
                        if (!res.ok) anyCommandFailed = true;
                        std::cout << res.toJson().dump(2) << "\n";
                        handledSingleObject = true;
                    } else {
                        jsonlMode = true;
                    }
                } else {
                    // Fall through to JSONL mode so executeCommandJson emits structured INVALID_ARGUMENT.
                    jsonlMode = true;
                }
            } else if (firstNonWs != std::string::npos && content[firstNonWs] != '[') {
                jsonlMode = true;
            }
        }

        if (!handledSingleObject) {
            if (jsonlMode) {
                std::istringstream lines(content);
                std::string line;
                // std::getline preserves embedded '\0' bytes, allowing executeCommandJson to reject them.
                while (std::getline(lines, line)) {
                    const auto first = line.find_first_not_of(" \t\r\n");
                    if (first == std::string::npos) continue;
                    const auto res = animpro::scene::executeCommandJson(scene, line);
                    if (!res.ok) anyCommandFailed = true;
                    std::cout << res.toJson().dump() << "\n";
                }
            } else {
                if (content.find('\0') != std::string::npos) {
                    std::cerr << "Error: --commands file '" << commandsPath << "' contains embedded NUL byte\n";
                    return 2;
                }
                const nlohmann::json arr =
                    nlohmann::json::parse(content.begin(), content.end(), nullptr, /*allow_exceptions=*/false);
                if (arr.is_discarded() || !arr.is_array()) {
                    std::cerr << "Error: Malformed JSON command array in '" << commandsPath << "'\n";
                    return 2;
                }
                nlohmann::json results = nlohmann::json::array();
                for (const auto& cmd : arr) {
                    const auto res = animpro::scene::executeCommandJson(scene, cmd.dump());
                    if (!res.ok) anyCommandFailed = true;
                    results.push_back(res.toJson());
                }
                std::cout << results.dump(2) << "\n";
            }
        }
    }

    if (!outPath.empty() && !anyCommandFailed) {
        const auto saveRes = scene.saveAproAtomic(outPath);
        if (!saveRes.ok) {
            std::cerr << "Error saving --out '" << outPath << "': " << saveRes.message << "\n";
            return 2;
        }
    }

    if (printSummary) {
        std::cerr << scene.buildSummaryJson(200, false, false).dump() << "\n";
    }

    return anyCommandFailed ? 1 : 0;
}
