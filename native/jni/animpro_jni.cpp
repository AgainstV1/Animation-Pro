#include <jni.h>

#include "animpro/animpro_engine_c.h"

#include <cstdint>

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_animationpro_engine_NativeEngine_nativeCreate(JNIEnv* /*env*/, jobject /*thiz*/) {
    return static_cast<jlong>(reinterpret_cast<uintptr_t>(animpro_create()));
}

JNIEXPORT void JNICALL
Java_com_animationpro_engine_NativeEngine_nativeDestroy(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    if (handle == 0) return;
    animpro_destroy(reinterpret_cast<AnimProEngine*>(static_cast<uintptr_t>(handle)));
}

JNIEXPORT jstring JNICALL
Java_com_animationpro_engine_NativeEngine_nativeExecuteCommand(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jstring commandJson) {
    const char* cmdChars = nullptr;
    if (commandJson != nullptr) {
        cmdChars = env->GetStringUTFChars(commandJson, nullptr);
        if (cmdChars == nullptr) return nullptr; // OOM pending
    }
    AnimProEngine* engine = (handle == 0)
        ? nullptr
        : reinterpret_cast<AnimProEngine*>(static_cast<uintptr_t>(handle));

    const char* resChars = animpro_execute_command(engine, cmdChars);
    if (cmdChars != nullptr) {
        env->ReleaseStringUTFChars(commandJson, cmdChars);
    }
    jstring out = env->NewStringUTF(resChars ? resChars : "");
    animpro_free_string(resChars);
    return out;
}

JNIEXPORT jstring JNICALL
Java_com_animationpro_engine_NativeEngine_nativeGetSnapshotJson(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jint maxObjects,
    jboolean includeKeyframes,
    jboolean includeMaterials) {
    AnimProEngine* engine = (handle == 0)
        ? nullptr
        : reinterpret_cast<AnimProEngine*>(static_cast<uintptr_t>(handle));
    const char* snap = animpro_get_snapshot_json(
        engine,
        static_cast<int>(maxObjects),
        includeKeyframes ? 1 : 0,
        includeMaterials ? 1 : 0);
    jstring out = env->NewStringUTF(snap ? snap : "");
    animpro_free_string(snap);
    return out;
}

JNIEXPORT jint JNICALL
Java_com_animationpro_engine_NativeEngine_nativeSetFrame(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jdouble frame) {
    AnimProEngine* engine = (handle == 0)
        ? nullptr
        : reinterpret_cast<AnimProEngine*>(static_cast<uintptr_t>(handle));
    return static_cast<jint>(animpro_set_frame(engine, static_cast<double>(frame)));
}

} // extern "C"
