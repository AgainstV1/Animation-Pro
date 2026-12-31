# AGENTS.md — Animation Pro (Blender 5.3.1 Android Pivot)

Conventions and hard invariants for developers and autonomous agents working in `/home/antigravity/Animation-Pro`.

## 1. Architecture Rules
- **Option A runtime:** Reuse prebuilt `libblender.so` (`arm64-v8a`, `minSdk 31`) from `Wanderson-Magalhaes/blender_for_android` (`v5.3.1-android`). Do **not** rebuild Blender's 73 C++ dependencies from scratch or commit the APK/extracted `.so` blobs to Git.
- **Exact JNI class:** Keep `org.blender.blender.BlenderActivity` and its 3 native methods (`nativeOnCommitText`, `nativeOnKey`, `nativeOpenMainFile`) and 3 callbacks (`showKeyboard`, `hideKeyboard`, `openUrl`) intact while keeping `applicationId = "com.animationpro"`.
- **16 KB alignment & packaging:** Maintain `useLegacyPackaging = true`, `android:extractNativeLibs="true"`, and `noCompress += "zip"`.
- **Manifest service:** Register `com.animationpro.core.enginebridge.McpForegroundService` with `android:exported="false"` and `android:foregroundServiceType="dataSync"`.

## 2. Blender 5.3.1 Python API Rules (`blender_addon/animation_pro_mcp/`)
- EEVEE identifier is **`BLENDER_EEVEE`** (never `BLENDER_EEVEE_NEXT`).
- MP4 export MUST set `scene.render.image_settings.media_type = 'VIDEO'` **before** `file_format = 'FFMPEG'`, `ffmpeg.format = 'MPEG4'`, `ffmpeg.codec = 'H264'`.
- Layered Actions use `bpy_extras.anim_utils.action_get_channelbag_for_slot()` (not direct `action.fcurves`).
- Do not set deprecated `Material.use_nodes` or `World.use_nodes`.
- Keep all addon modules **pure Python 3.13 stdlib** (no external `pip` dependencies).

## 3. Android UI & Performance Rules
- Follow `/AppBuilding` modularity: keep state, logic, and UI separated; use `:core:designsystem` (`AnTheme`, `StudioIcons`, `StudioControls`) everywhere; **zero `material-icons-extended` dependency**.
- **Isolated playback state:** `PlaybackStateHolder` lives separately from `StudioUiState`. **ONLY** `TimelinePanel` may collect `playheadFrame`, `playheadSec`, `isPlaying`, `frameRange`, or `fps`.
- **Pass-through viewport:** Never place opaque backgrounds or click handlers across the center of `ViewportHudOverlay`.
- **Touch targets:** Keep all interactive tablet controls at `>= 48.dp` (`AnDimens.TouchTargetMin`).

## 4. Security Rules
- Default MCP bind is `127.0.0.1:9876`. When LAN mode is enabled, disable `trust_loopback` and enforce Bearer auth.
- Encrypt API keys and MCP Bearer tokens via `AndroidKeystoreCipher` (`AES/GCM/NoPadding`) + DataStore Preferences (no `EncryptedSharedPreferences`).
- Never log, hardcode, or commit API keys, Bearer tokens, or signing secrets.

## 5. Verification Commands
```bash
# Core unit tests (offline-safe)
./gradlew --no-daemon --offline :core:model:test :core:datastore:testDebugUnitTest :core:engine-bridge:testDebugUnitTest :core:ai:test

# Assemble debug APK
./gradlew --no-daemon --offline :app:assembleDebug

# Python addon tests
pytest blender_addon/tests
```
