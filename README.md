# Animation Pro

Android clone of Blender that renders, animates, and creates 3D scenes on-device with a clean Adobe-style UI (companion to **EditPro** and **MotionPro**), BYOK AI agent automation, and full manual authoring.

- **Canonical Coordinate System**: Right-handed **`+Y`-up**, `1 unit = 1 meter`, cameras & lights look down local **`-Z`** (optional `Rx(-90°)` conversion for Blender Z-up assets).
- **Package ID**: `com.animationpro` (`com.animationpro.fast` for non-debuggable `fast` buildType).
- **License**: MIT (`Copyright (c) 2026 AgainstV1`).

## Architecture Overview

Animation Pro uses a hybrid **C++20 native engine + OpenGL ES 3.0 viewport + CPU BVH path tracer + Kotlin/Jetpack Compose UI** architecture unified around a single declarative JSON command bus:

- **`native/`** — Pure C++20 engine (`core/math`, `core/scene`, `.apro` atomic I/O, C ABI `animpro_engine_c.h`), host CLI (`animpro_cli`), `doctest` suite, and Android JNI bridge (`jni/animpro_jni.cpp`).
- **`core/model`** *(pure JVM)* — Immutable snapshots, math types, enums, and the 15-entry `ErrorCode` contract (zero `android.*` / `androidx.*` imports).
- **`core/scene-protocol`** *(pure JVM)* — Single source of truth for the 32-tool strict JSON Schema catalog (`ToolCatalog.kt`), `CommandValidator`, bounded `HistoryStack` (Undo/Redo, drag coalescing, `batchId` turn rollback), and `SceneCommandBus`.
- **`core/{templates,ai,datastore,engine-bridge,export,designsystem}`** & **`feature/{viewport,outliner,inspector,timeline,nodeeditor,aiassistant}`** & **`app/`** — Multi-module Gradle scaffold (`8.13`, AGP `8.13.2`, Kotlin `2.3.20`, Compose BOM `2026.06.01`, `compileSdk 36`, `minSdk 26`, `jvmTarget 17`).

See [`AGENTS.md`](AGENTS.md) for the complete 32-tool `SceneCommand` JSON contract and safety guardrails.

## Milestone M1 Status

Implemented in M1:
- Android NDK `28.2.13676358` & CMake `3.31.6` toolchain setup and 16 KB ELF page-size alignment packaging.
- Pure C++20 math library (`Vec2/3/4`, `Mat4`, `Quat` w/ shortest-arc `slerp`, `Ray`/`AABB`, `Transform` w/ shear detection, sRGB/linear + ACES tone mapping, `Rx(-90°)` Z↔Y conversion).
- Pure C++20 scene graph (collections, hierarchy cycle detection `PARENT_CYCLE`, `keepWorldTransform`, `.001` naming, flags cascade, search/filter, selection, shallow/deep duplicate, delete w/ `NO_ACTIVE_CAMERA` warning, atomic `.apro` save/load, 10 M1 command tools + explicit `UNSUPPORTED_TOOL` for the 22 M2–M5 tools).
- C ABI (`animpro_engine_c.h`), host CLI (`animpro_cli`), JNI bridge (`libanimpro_jni.so`), and `doctest` test suite.
- Pure-JVM `:core:model` and `:core:scene-protocol` with comprehensive unit tests, import purity checks, and `AGENTS.md` schema sync check.

## Build & Test Commands

### Host C++20 Engine & CLI (Linux)
```bash
cmake -S native -B native/build-host -G Ninja -DBUILD_ANDROID=OFF
cmake --build native/build-host
ctest --test-dir native/build-host --output-on-failure
```

### Pure-JVM Unit Tests
```bash
./gradlew --no-daemon :core:model:test :core:scene-protocol:test
```

### Android Compile & APK Builds
```bash
./gradlew --no-daemon compileDebugKotlin
./gradlew --no-daemon assembleDebug assembleFast
```

### 16 KB Page-Size Verification
```bash
/opt/android-sdk/build-tools/35.0.0/zipalign -c -P 16 -v 4 app/build/outputs/apk/debug/AnimationPro.apk
/opt/android-sdk/build-tools/35.0.0/zipalign -c -P 16 -v 4 app/build/outputs/apk/fast/AnimationPro-fast.apk
```
