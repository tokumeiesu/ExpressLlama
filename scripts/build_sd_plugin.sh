#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles leejet/stable-diffusion.cpp (sd-cli + optional sd-server) for Android arm64-v8a
# with Vulkan GPU + CPU fallback and stages binaries into engine-plugin-sd/src/main/jniLibs/arm64-v8a/.

SRC_DIR="${1:?Usage: $0 <stable-diffusion-cpp-src-dir> [output-jnilibs-dir]}"
OUT_DIR="${2:-engine-plugin-sd/src/main/jniLibs/arm64-v8a}"

: "${ANDROID_NDK:?ANDROID_NDK must be set}"

GLSLC_BIN="${VULKAN_GLSLC_EXECUTABLE:-$(command -v glslc || true)}"
BUILD_DIR="$(mktemp -d)"
trap 'rm -rf "$BUILD_DIR"' EXIT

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
  -DSD_BUILD_SHARED_LIBS=ON \
  "${EXTRA_ARGS[@]}"

cmake --build "$BUILD_DIR" -j "$(nproc)"

rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR"

SD_CLI="$(find "$BUILD_DIR" -type f -name 'sd-cli' -o -name 'sd' | head -n 1 || true)"
if [[ -z "$SD_CLI" ]]; then
  echo "ERROR: sd-cli binary not found under $BUILD_DIR" >&2
  exit 1
fi
cp "$SD_CLI" "$OUT_DIR/libsd_cli.so"
chmod 0755 "$OUT_DIR/libsd_cli.so"

SD_SRV="$(find "$BUILD_DIR" -type f -name 'sd-server' | head -n 1 || true)"
if [[ -n "$SD_SRV" ]]; then
  cp "$SD_SRV" "$OUT_DIR/libsd_server.so"
  chmod 0755 "$OUT_DIR/libsd_server.so"
fi

while IFS= read -r -d '' so_file; do
  cp -L "$so_file" "$OUT_DIR/$(basename "$so_file")"
  chmod 0755 "$OUT_DIR/$(basename "$so_file")"
done < <(find "$BUILD_DIR/bin" -maxdepth 2 \( -type f -o -type l \) -name '*.so*' -print0 2>/dev/null || true)

LIBCXX="${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so"
if [[ -f "$LIBCXX" && ! -f "$OUT_DIR/libc++_shared.so" ]]; then
  cp "$LIBCXX" "$OUT_DIR/libc++_shared.so"
  chmod 0755 "$OUT_DIR/libc++_shared.so"
fi

ls -lh "$OUT_DIR"
