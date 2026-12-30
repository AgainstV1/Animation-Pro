#pragma once

#include "animpro/scene/scene.hpp"

#include <string>

namespace animpro::scene {

/*
 * Executes a single SceneCommand JSON envelope against `scene`.
 * Never throws: parses with allow_exceptions=false and catches allocation errors.
 * Implements the 10 M1 tools and returns UNSUPPORTED_TOOL for the 22 deferred tools.
 */
CommandResult executeCommandJson(Scene& scene, const std::string& commandJson);

/* Builds a compact JSON SceneSnapshot matching animpro_get_snapshot_json. */
std::string buildSnapshotJson(
    const Scene& scene,
    int maxObjects,
    bool includeKeyframes,
    bool includeMaterials);

} // namespace animpro::scene
