#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles leejet/stable-diffusion.cpp (sd-cli) directly into app/src/main/jniLibs/arm64-v8a/
# with static linking + llvm-strip to keep the embedded APK compact (Vulkan GPU + ARM64 CPU).
# Also writes app/src/main/assets/sd-engine-meta.json so ExpressLlama probes it at the exact same
# priority & startup stage as llama.cpp.

SRC_DIR="${1:?Usage: $0 <stable-diffusion-cpp-src-dir> [output-jnilibs-dir] [meta-json-path]}"
OUT_DIR="${2:-app/src/main/jniLibs/arm64-v8a}"
META_OUT="${3:-app/src/main/assets/sd-engine-meta.json}"

: "${ANDROID_NDK:?ANDROID_NDK must be set}"

GLSLC_BIN="${VULKAN_GLSLC_EXECUTABLE:-$(command -v glslc || true)}"
BUILD_DIR="$(mktemp -d)"
trap 'rm -rf "$BUILD_DIR"' EXIT

BACKENDS='["cpu"]'
EXTRA_ARGS=()
if [[ -n "$GLSLC_BIN" ]]; then
  VK_INC_STAGE="$BUILD_DIR/vk-include"
  mkdir -p "$VK_INC_STAGE"
  for src_inc in "${VULKAN_SDK:-}/include" "/usr/include"; do
    if [[ -d "$src_inc/vulkan" && -f "$src_inc/vulkan/vulkan.hpp" ]]; then
      cp -r "$src_inc/vulkan" "$VK_INC_STAGE/"
      [[ -d "$src_inc/vk_video" ]] && cp -r "$src_inc/vk_video" "$VK_INC_STAGE/"
      break
    fi
  done
  if [[ -f "$VK_INC_STAGE/vulkan/vulkan.hpp" ]]; then
    BACKENDS='["vulkan","cpu"]'
    EXTRA_ARGS+=(
      "-DSD_VULKAN=ON"
      "-DVulkan_INCLUDE_DIR=${VK_INC_STAGE}"
      "-DVulkan_GLSLC_EXECUTABLE=${GLSLC_BIN}"
      "-DCMAKE_CXX_FLAGS=-I${VK_INC_STAGE}"
    )
  fi
fi

cmake -S "$SRC_DIR" -B "$BUILD_DIR" -G Ninja \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_TOOLCHAIN_FILE="${ANDROID_NDK}/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-28 \
  -DCMAKE_INSTALL_RPATH='$ORIGIN' \
  -DCMAKE_BUILD_WITH_INSTALL_RPATH=ON \
  -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
  -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
  -DGGML_NATIVE=OFF \
  -DGGML_OPENMP=OFF \
  -DSD_BUILD_SHARED_LIBS=OFF \
  -DBUILD_SHARED_LIBS=OFF \
  "${EXTRA_ARGS[@]}"

cmake --build "$BUILD_DIR" --target sd-cli -j "$(nproc)"

mkdir -p "$OUT_DIR" "$(dirname "$META_OUT")"

SD_CLI="$(find "$BUILD_DIR" -type f \( -name 'sd-cli' -o -name 'sd' \) | head -n 1 || true)"
if [[ -z "$SD_CLI" ]]; then
  echo "ERROR: sd-cli binary not found under $BUILD_DIR" >&2
  exit 1
fi

STRIP="${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
cp "$SD_CLI" "$OUT_DIR/libsd_cli.so"
chmod 0755 "$OUT_DIR/libsd_cli.so"
if [[ -x "$STRIP" ]]; then
  "$STRIP" --strip-unneeded "$OUT_DIR/libsd_cli.so" || true
fi

LIBCXX="${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so"
if [[ -f "$LIBCXX" && ! -f "$OUT_DIR/libc++_shared.so" ]]; then
  cp "$LIBCXX" "$OUT_DIR/libc++_shared.so"
  chmod 0755 "$OUT_DIR/libc++_shared.so"
fi

SHORT_SHA="$(git -C "$SRC_DIR" rev-parse --short HEAD 2>/dev/null || echo unknown)"
FULL_SHA="$(git -C "$SRC_DIR" rev-parse HEAD 2>/dev/null || echo unknown)"
cat > "$META_OUT" <<EOF
{
  "versionTag": "sd-${SHORT_SHA}",
  "commit": "${FULL_SHA}",
  "backends": ${BACKENDS},
  "embedded": true
}
EOF

ls -lh "$OUT_DIR/libsd_cli.so" "$META_OUT"
