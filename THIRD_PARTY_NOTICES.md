# Third-Party Notices

Animation Pro is distributed under the **GNU General Public License v2.0 or later (GPL-2.0-or-later)**; see [`LICENSE`](LICENSE) for the full license text.

This project builds on and integrates the following third-party software and components:

## 1. Blender (Blender Foundation)
- **Project**: Blender 5.3.1 — https://www.blender.org/
- **Copyright**: Copyright © Blender Foundation and contributors
- **License**: GNU General Public License v2.0 or later (`GPL-2.0-or-later`)
- **Source**: https://projects.blender.org/blender/blender
- **Notes**: Animation Pro uses the real Blender 5.3.1 runtime (Cycles, Embree, EEVEE/Vulkan, FFmpeg, USD, OpenVDB, Alembic, MaterialX, OpenSubdiv, and embedded Python 3.13 + NumPy) via the Android port listed below.

## 2. Blender for Android (`Wanderson-Magalhaes/blender_for_android`)
- **Project**: https://github.com/Wanderson-Magalhaes/blender_for_android
- **Release / Tag**: `v5.3.1-android`
- **Artifact**: `Blender-Android-5.3.1-Full-Standard.apk`
- **Size**: `249,715,527` bytes (~239 MiB)
- **SHA-256**: `a3ae5c6daafd152ce178b4015c0c13289db5855b8e30c3a3de4b3f55fd1d0f1d`
- **Copyright**: Copyright © Wanderson Magalhães and contributors (incorporating upstream Blender Foundation code)
- **License**: GNU General Public License v2.0 or later (`GPL-2.0-or-later`)
- **Notes**: Prebuilt `arm64-v8a` native libraries (`libblender.so`, `libpython3.13.so`, `libpython3_13_bin.so`, and runtime dependencies) and `assets/blender_runtime.zip` are **not** committed to this Git repository. They are fetched and SHA-256-verified at build time by `scripts/fetch_blender_runtime.sh`.

## 3. Prior Animation Pro Contributions
- **Project**: `AgainstV1/Animation-Pro`
- **Copyright**: Copyright © 2026 AgainstV1 and contributors
- **Notes**: Earlier pre-pivot work (preserved in Git under tag `archive/pre-pivot-custom-engine`) was originally authored under the MIT License; current pivoted Animation Pro code integrating Blender 5.3.1 is distributed under `GPL-2.0-or-later`.

## 4. Bundled Open-Source Runtime Dependencies (via Blender 5.3.1)
The upstream `Blender-Android-5.3.1-Full-Standard.apk` runtime includes native builds of open-source libraries including (non-exhaustive): Python 3.13, NumPy, FFmpeg (with H.264/MP4 support), Intel Embree, OpenImageIO, OpenEXR, OpenColorIO, OpenSubdiv, OpenVDB, Alembic, MaterialX, USD, TBB, and LLVM. Please refer to the upstream Blender license documentation (`datafiles/license` inside `blender_runtime.zip`) and `Wanderson-Magalhaes/blender_for_android` release `v5.3.1-android` for complete upstream dependency attributions and licenses.
