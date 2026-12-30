#pragma once
#include <stdint.h>

#if defined(_WIN32)
  #if defined(ANIMPRO_SHARED_EXPORTS)
    #define ANIMPRO_API __declspec(dllexport)
  #else
    #define ANIMPRO_API
  #endif
#elif defined(__GNUC__) || defined(__clang__)
  #if defined(ANIMPRO_SHARED_EXPORTS)
    #define ANIMPRO_API __attribute__((visibility("default")))
  #else
    #define ANIMPRO_API
  #endif
#else
  #define ANIMPRO_API
#endif

#ifdef __cplusplus
extern "C" {
#endif

typedef struct AnimProEngine AnimProEngine;

/* Creates a new Animation Pro engine instance. Returns NULL on allocation failure. */
ANIMPRO_API AnimProEngine* animpro_create(void);

/* Destroys an engine instance. Safe no-op on NULL. */
ANIMPRO_API void animpro_destroy(AnimProEngine* engine);

/*
 * Executes a single SceneCommand JSON envelope and returns a heap-allocated
 * null-terminated UTF-8 JSON CommandResult string.
 * Every non-NULL returned pointer MUST be freed exactly once via animpro_free_string.
 */
ANIMPRO_API const char* animpro_execute_command(
    AnimProEngine* engine,
    const char* command_json);

/*
 * Returns a heap-allocated null-terminated UTF-8 JSON SceneSnapshot string.
 * max_objects is clamped to [1, 200] if > 0 (defaults to 200 if <= 0).
 * Every non-NULL returned pointer MUST be freed exactly once via animpro_free_string.
 */
ANIMPRO_API const char* animpro_get_snapshot_json(
    AnimProEngine* engine,
    int max_objects,
    int include_keyframes,
    int include_materials);

/*
 * Sets current evaluation frame (validated finite and clamped to [0, 100000]).
 * Returns 0 on success, -1 on NULL engine or non-finite frame.
 */
ANIMPRO_API int animpro_set_frame(AnimProEngine* engine, double frame);

/*
 * M1 stub: validates engine/output buffer (-1 if invalid), then returns -2
 * (UNSUPPORTED: offline path tracer is scheduled for milestone M4) without
 * modifying out_rgba8.
 */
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
    void* user);

/*
 * Frees a string returned by animpro_execute_command or animpro_get_snapshot_json.
 * Safe no-op on NULL.
 */
ANIMPRO_API void animpro_free_string(const char* str);

#ifdef __cplusplus
}
#endif
