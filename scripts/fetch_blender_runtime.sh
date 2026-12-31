#!/usr/bin/env bash
# Fetch, verify, extract, and patch the prebuilt Blender 5.3.1 Android runtime
# from Wanderson-Magalhaes/blender_for_android (release v5.3.1-android).
#
# SPDX-License-Identifier: GPL-2.0-or-later
#
# Usage:
#   scripts/fetch_blender_runtime.sh [OPTIONS]
#
# Options:
#   --cache-dir DIR   Cache directory for the downloaded APK (default: .cache/blender_runtime)
#   --no-download     Do not download; require the APK to already exist in --cache-dir
#   --check-only      Validate environment, flags, and (if present) cached APK/extracted libs without downloading or modifying files
#   -h, --help        Show this help message

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

BLENDER_RELEASE_TAG="v5.3.1-android"
APK_NAME="Blender-Android-5.3.1-Full-Standard.apk"
APK_URL="https://github.com/Wanderson-Magalhaes/blender_for_android/releases/download/${BLENDER_RELEASE_TAG}/${APK_NAME}"
EXPECTED_SHA256="a3ae5c6daafd152ce178b4015c0c13289db5855b8e30c3a3de4b3f55fd1d0f1d"

CACHE_DIR="${REPO_ROOT}/.cache/blender_runtime"
NO_DOWNLOAD=0
CHECK_ONLY=0

JNILIBS_DIR="${REPO_ROOT}/app/src/main/jniLibs/arm64-v8a"
ASSETS_DIR="${REPO_ROOT}/app/src/main/assets"
RUNTIME_ZIP="${ASSETS_DIR}/blender_runtime.zip"
RUNTIME_REV="${ASSETS_DIR}/blender_runtime.rev"
ADDON_SRC_DIR="${REPO_ROOT}/blender_addon/animation_pro_mcp"
ADDON_ZIP_PREFIX="scripts/startup/animation_pro_mcp"

usage() {
    sed -n '2,14p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --cache-dir)
            if [[ $# -lt 2 ]]; then
                echo "ERROR: --cache-dir requires a directory argument" >&2
                exit 2
            fi
            CACHE_DIR="$2"
            shift 2
            ;;
        --no-download)
            NO_DOWNLOAD=1
            shift
            ;;
        --check-only)
            CHECK_ONLY=1
            shift
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo "ERROR: Unknown option: $1" >&2
            usage >&2
            exit 2
            ;;
    esac
done

APK_PATH="${CACHE_DIR}/${APK_NAME}"

find_elf_tool() {
    if command -v readelf >/dev/null 2>&1; then
        echo "readelf"
        return 0
    fi
    local sdk_root="${ANDROID_HOME:-/opt/android-sdk}"
    if [[ -d "${sdk_root}/ndk" ]]; then
        local candidate
        candidate="$(find "${sdk_root}/ndk" -name llvm-readobj -type f 2>/dev/null | sort -V | tail -n 1 || true)"
        if [[ -n "${candidate}" ]]; then
            echo "${candidate}"
            return 0
        fi
    fi
    if command -v llvm-readobj >/dev/null 2>&1; then
        echo "$(command -v llvm-readobj)"
        return 0
    fi
    return 1
}

compute_sha256() {
    local file="$1"
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "${file}" | awk '{print $1}'
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "${file}" | awk '{print $1}'
    else
        python3 - "${file}" <<'PY'
import hashlib, sys
h = hashlib.sha256()
with open(sys.argv[1], "rb") as f:
    for chunk in iter(lambda: f.read(1024 * 1024), b""):
        h.update(chunk)
print(h.hexdigest())
PY
    fi
}

verify_apk_sha256() {
    local file="$1"
    local actual
    actual="$(compute_sha256 "${file}")"
    if [[ "${actual}" != "${EXPECTED_SHA256}" ]]; then
        echo "ERROR: SHA-256 mismatch for ${file}" >&2
        echo "  expected: ${EXPECTED_SHA256}" >&2
        echo "  actual:   ${actual}" >&2
        return 1
    fi
    echo "OK: SHA-256 verified (${actual})"
}

check_elf_alignment() {
    local dir="$1"
    if [[ ! -d "${dir}" ]]; then
        echo "WARN: jniLibs directory not found: ${dir}"
        return 0
    fi
    local tool
    if ! tool="$(find_elf_tool)"; then
        echo "WARN: Neither readelf nor llvm-readobj found; skipping 16 KB ELF alignment check"
        return 0
    fi

    local pass=0
    local warn=0
    local total=0
    shopt -s nullglob
    local so_files=("${dir}"/*.so)
    shopt -u nullglob

    if [[ ${#so_files[@]} -eq 0 ]]; then
        echo "WARN: No .so files found in ${dir}"
        return 0
    fi

    echo "Checking 16 KB (0x4000) ELF LOAD segment alignment using ${tool}..."
    for so in "${so_files[@]}"; do
        total=$((total + 1))
        local bad=0
        if [[ "$(basename "${tool}")" == "llvm-readobj" ]]; then
            # Parse llvm-readobj --program-headers output
            bad="$(python3 - "${tool}" "${so}" <<'PY'
import re, subprocess, sys
out = subprocess.check_output([sys.argv[1], "--program-headers", sys.argv[2]], text=True, errors="replace")
bad = 0
in_load = False
for line in out.splitlines():
    if "Type: PT_LOAD" in line:
        in_load = True
    elif line.strip().startswith("Type:"):
        in_load = False
    elif in_load and "Alignment:" in line:
        m = re.search(r"Alignment:\s*(0x[0-9a-fA-F]+|\d+)", line)
        if m:
            val = int(m.group(1), 0)
            if val < 0x4000 or (val % 0x4000) != 0:
                bad += 1
print(bad)
PY
)"
        else
            # Parse readelf -lW output
            bad="$(readelf -lW "${so}" | awk '
                $1 == "LOAD" {
                    align = $NF
                    # Convert hex alignment string (e.g. 0x4000) to decimal
                    if (align ~ /^0x/) {
                        v = strtonum(align)
                    } else {
                        v = align + 0
                    }
                    if (v < 16384 || (v % 16384) != 0) bad++
                }
                END { print bad + 0 }
            ')"
        fi

        if [[ "${bad}" -eq 0 ]]; then
            pass=$((pass + 1))
        else
            warn=$((warn + 1))
            echo "WARN: ${so##*/} has ${bad} LOAD segment(s) not 16 KB (0x4000) aligned"
        fi
    done

    echo "ELF 16 KB alignment summary: ${pass}/${total} PASS, ${warn} WARN"
}

inject_addon_and_update_rev() {
    local zip_path="$1"
    local rev_path="$2"
    local addon_dir="$3"
    local zip_prefix="$4"

    python3 - "${zip_path}" "${rev_path}" "${addon_dir}" "${zip_prefix}" <<'PY'
import hashlib
import os
import sys
import tempfile
import zipfile

zip_path, rev_path, addon_dir, zip_prefix = sys.argv[1:5]
prefix_norm = zip_prefix.rstrip("/") + "/"

if os.path.isdir(addon_dir):
    print(f"Injecting addon from {addon_dir} into {prefix_norm} inside {zip_path}...")
    dir_name = os.path.dirname(zip_path) or "."
    fd, tmp_path = tempfile.mkstemp(prefix=".blender_runtime_", suffix=".zip", dir=dir_name)
    os.close(fd)
    try:
        with zipfile.ZipFile(zip_path, "r") as zin, zipfile.ZipFile(tmp_path, "w") as zout:
            # Copy existing entries except any previous copy of the addon
            for item in zin.infolist():
                if item.filename.startswith(prefix_norm):
                    continue
                data = zin.read(item.filename)
                zout.writestr(item, data)

            # Inject addon files (excluding __pycache__ and .pyc/.pyo)
            injected = 0
            for root, dirs, files in sorted(os.walk(addon_dir)):
                dirs[:] = sorted(d for d in dirs if d != "__pycache__")
                for fname in sorted(files):
                    if fname.endswith((".pyc", ".pyo")):
                        continue
                    src = os.path.join(root, fname)
                    rel = os.path.relpath(src, addon_dir).replace(os.sep, "/")
                    arcname = prefix_norm + rel
                    zout.write(src, arcname=arcname, compress_type=zipfile.ZIP_DEFLATED)
                    injected += 1
        os.replace(tmp_path, zip_path)
        print(f"OK: Injected {injected} file(s) into {prefix_norm}")
    except Exception:
        if os.path.exists(tmp_path):
            os.remove(tmp_path)
        raise
else:
    print(f"INFO: Addon directory not found ({addon_dir}); leaving runtime zip unpatched.")

h = hashlib.sha256()
with open(zip_path, "rb") as f:
    for chunk in iter(lambda: f.read(1024 * 1024), b""):
        h.update(chunk)
rev = h.hexdigest()[:16]
with open(rev_path, "w", encoding="utf-8") as f:
    f.write(rev + "\n")
print(f"OK: Wrote {rev_path} = {rev}")
PY
}

# --- Validate required host tools ---
for cmd in python3 unzip; do
    if ! command -v "${cmd}" >/dev/null 2>&1; then
        echo "ERROR: Required tool not found on PATH: ${cmd}" >&2
        exit 1
    fi
done

if [[ "${CHECK_ONLY}" -eq 1 ]]; then
    echo "=== fetch_blender_runtime.sh --check-only ==="
    echo "Release tag:     ${BLENDER_RELEASE_TAG}"
    echo "APK URL:         ${APK_URL}"
    echo "Expected SHA256: ${EXPECTED_SHA256}"
    echo "Cache dir:       ${CACHE_DIR}"
    echo "APK path:        ${APK_PATH}"
    echo "Addon source:    ${ADDON_SRC_DIR} ($( [[ -d "${ADDON_SRC_DIR}" ]] && echo "present" || echo "absent" ))"
    if elf_tool="$(find_elf_tool)"; then
        echo "ELF tool:        ${elf_tool}"
    else
        echo "ELF tool:        (missing)"
    fi
    if [[ -f "${APK_PATH}" ]]; then
        verify_apk_sha256 "${APK_PATH}"
    else
        echo "INFO: Cached APK not present yet."
    fi
    if [[ -d "${JNILIBS_DIR}" ]]; then
        check_elf_alignment "${JNILIBS_DIR}"
    else
        echo "INFO: ${JNILIBS_DIR} not present yet."
    fi
    if [[ -f "${RUNTIME_ZIP}" ]]; then
        echo "Runtime zip:     ${RUNTIME_ZIP} ($(compute_sha256 "${RUNTIME_ZIP}" | cut -c1-16))"
    fi
    if [[ -f "${RUNTIME_REV}" ]]; then
        echo "Runtime rev:     $(cat "${RUNTIME_REV}")"
    fi
    exit 0
fi

# --- Download APK if needed ---
if [[ ! -f "${APK_PATH}" ]]; then
    if [[ "${NO_DOWNLOAD}" -eq 1 ]]; then
        echo "ERROR: --no-download set and APK not found at ${APK_PATH}" >&2
        exit 1
    fi
    if ! command -v curl >/dev/null 2>&1; then
        echo "ERROR: curl is required to download the Blender APK" >&2
        exit 1
    fi
    mkdir -p "${CACHE_DIR}"
    echo "Downloading ${APK_NAME} from ${APK_URL}..."
    curl -fL --retry 3 --retry-delay 2 -o "${APK_PATH}.part" "${APK_URL}"
    mv "${APK_PATH}.part" "${APK_PATH}"
else
    echo "Using cached APK: ${APK_PATH}"
fi

verify_apk_sha256 "${APK_PATH}"

# --- Extract native libraries ---
echo "Extracting lib/arm64-v8a/*.so to ${JNILIBS_DIR}..."
rm -rf "${JNILIBS_DIR}"
mkdir -p "${JNILIBS_DIR}"
unzip -q -j -o "${APK_PATH}" "lib/arm64-v8a/*.so" -d "${JNILIBS_DIR}"
SO_COUNT="$(find "${JNILIBS_DIR}" -maxdepth 1 -name '*.so' | wc -l | tr -d ' ')"
echo "OK: Extracted ${SO_COUNT} native libraries"

# --- Check 16 KB ELF LOAD alignment on all extracted .so files ---
check_elf_alignment "${JNILIBS_DIR}"

# --- Extract blender_runtime.zip ---
echo "Extracting assets/blender_runtime.zip to ${ASSETS_DIR}..."
mkdir -p "${ASSETS_DIR}"
unzip -q -j -o "${APK_PATH}" "assets/blender_runtime.zip" -d "${ASSETS_DIR}"

# --- Inject animation_pro_mcp addon (if present) and update blender_runtime.rev ---
inject_addon_and_update_rev "${RUNTIME_ZIP}" "${RUNTIME_REV}" "${ADDON_SRC_DIR}" "${ADDON_ZIP_PREFIX}"

echo "DONE: Blender 5.3.1 runtime staged successfully."
