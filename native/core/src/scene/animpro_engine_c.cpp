#include "animpro/animpro_engine_c.h"
#include "animpro/scene/command_dispatcher.hpp"
#include "animpro/scene/scene.hpp"

#include <cstring>
#include <mutex>
#include <new>
#include <string>

struct AnimProEngine {
    std::mutex mutex;
    animpro::scene::Scene scene;
};

static const char* dupString(const std::string& s) noexcept {
    char* buf = new (std::nothrow) char[s.size() + 1];
    if (!buf) return nullptr;
    std::memcpy(buf, s.data(), s.size());
    buf[s.size()] = '\0';
    return buf;
}

extern "C" {

ANIMPRO_API AnimProEngine* animpro_create(void) {
    return new (std::nothrow) AnimProEngine();
}

ANIMPRO_API void animpro_destroy(AnimProEngine* engine) {
    delete engine;
}

ANIMPRO_API const char* animpro_execute_command(
    AnimProEngine* engine,
    const char* command_json) {
    try {
        if (!engine) {
            return dupString(animpro::scene::CommandResult::failure(
                "", "", animpro::scene::ErrorCode::INVALID_ARGUMENT, "Engine pointer is null").toJson().dump());
        }
        if (!command_json) {
            return dupString(animpro::scene::CommandResult::failure(
                "", "", animpro::scene::ErrorCode::INVALID_ARGUMENT, "command_json is null").toJson().dump());
        }
        std::lock_guard<std::mutex> lock(engine->mutex);
        const auto res = animpro::scene::executeCommandJson(engine->scene, command_json);
        return dupString(res.toJson().dump());
    } catch (const std::bad_alloc&) {
        return dupString(R"({"commandId":"","ok":false,"tool":"","code":"OUT_OF_MEMORY","message":"Out of memory","data":{},"warnings":[]})");
    } catch (...) {
        return dupString(R"({"commandId":"","ok":false,"tool":"","code":"INVALID_ARGUMENT","message":"Internal error in animpro_execute_command","data":{},"warnings":[]})");
    }
}

ANIMPRO_API const char* animpro_get_snapshot_json(
    AnimProEngine* engine,
    int max_objects,
    int include_keyframes,
    int include_materials) {
    try {
        if (!engine) {
            return dupString(R"({"ok":false,"code":"INVALID_ARGUMENT","message":"Engine pointer is null"})");
        }
        std::lock_guard<std::mutex> lock(engine->mutex);
        return dupString(animpro::scene::buildSnapshotJson(
            engine->scene,
            max_objects,
            include_keyframes != 0,
            include_materials != 0));
    } catch (const std::bad_alloc&) {
        return dupString(R"({"ok":false,"code":"OUT_OF_MEMORY","message":"Out of memory"})");
    } catch (...) {
        return dupString(R"({"ok":false,"code":"INVALID_ARGUMENT","message":"Internal error in animpro_get_snapshot_json"})");
    }
}

ANIMPRO_API int animpro_set_frame(AnimProEngine* engine, double frame) {
    if (!engine) return -1;
    try {
        std::lock_guard<std::mutex> lock(engine->mutex);
        return engine->scene.setFrame(frame) ? 0 : -1;
    } catch (...) {
        return -1;
    }
}

ANIMPRO_API int animpro_render_frame_rgba8(
    AnimProEngine* engine,
    int width,
    int height,
    int samples,
    int max_bounces,
    int transparent_bg,
    int denoise,
    int tone_map,
    uint8_t* out_rgba8,
    void (*progress_cb)(int done, int total, void* user),
    volatile int* cancel_flag,
    void* user) {
    (void)samples;
    (void)max_bounces;
    (void)transparent_bg;
    (void)denoise;
    (void)tone_map;
    (void)progress_cb;
    (void)cancel_flag;
    (void)user;
    if (!engine || !out_rgba8 || width <= 0 || height <= 0) {
        return -1;
    }
    // Offline CPU path tracer is scheduled for milestone M4.
    return -2;
}

ANIMPRO_API void animpro_free_string(const char* str) {
    delete[] str;
}

} // extern "C"
