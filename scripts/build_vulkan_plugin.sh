#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles llama.cpp for Android arm64-v8a with Vulkan GPU backend
# (for ARM Mali, Immortalis, Google Tensor, MediaTek Dimensity, Exynos, and Adreno Vulkan)
# and stages artifacts into engine-plugin-vulkan/src/main/jniLibs/arm64-v8a/.
#
# IMPORTANT: Pass a modern Vulkan SDK glslc (with GL_KHR_cooperative_matrix support)
# via VULKAN_GLSLC_EXECUTABLE. Do NOT rely on Android NDK r28/r29's bundled shaderc v2022.3,
# which lacks coopmat support (see ggml-org/llama.cpp#29373).
#
# Usage:
#   ANDROID_NDK=/path/to/ndk \
#   VULKAN_SDK=/path/to/vulkan-sdk \
#   ./scripts/build_vulkan_plugin.sh <llama-cpp-src-dir> [output-jnilibs-dir]

SRC_DIR="${1:?Usage: $0 <llama-cpp-src-dir> [output-jnilibs-dir]}"
OUT_DIR="${2:-engine-plugin-vulkan/src/main/jniLibs/arm64-v8a}"

: "${ANDROID_NDK:?ANDROID_NDK must be set}"

GLSLC_BIN="${VULKAN_GLSLC_EXECUTABLE:-}"
if [[ -z "$GLSLC_BIN" && -n "${VULKAN_SDK:-}" && -x "${VULKAN_SDK}/bin/glslc" ]]; then
  GLSLC_BIN="${VULKAN_SDK}/bin/glslc"
fi
if [[ -z "$GLSLC_BIN" ]]; then
  GLSLC_BIN="$(command -v glslc || true)"
fi
if [[ -z "$GLSLC_BIN" ]]; then
  echo "ERROR: glslc not found. Install LunarG Vulkan SDK and set VULKAN_SDK or VULKAN_GLSLC_EXECUTABLE." >&2
  exit 1
fi

echo "Using glslc: $GLSLC_BIN"
"$GLSLC_BIN" --version || true

BUILD_DIR="$(mktemp -d)"
trap 'rm -rf "$BUILD_DIR"' EXIT

# Stage header-only Khronos Vulkan headers (vulkan/ and vk_video/) from LunarG SDK / system
# without putting /usr/include on the Android NDK include path (which would shadow bionic headers).
VK_INC_STAGE="$BUILD_DIR/vk-include"
mkdir -p "$VK_INC_STAGE"
for src_inc in "${VULKAN_SDK:-}/include" "/usr/include"; do
  if [[ -d "$src_inc/vulkan" && -f "$src_inc/vulkan/vulkan.hpp" ]]; then
    cp -r "$src_inc/vulkan" "$VK_INC_STAGE/"
    [[ -d "$src_inc/vk_video" ]] && cp -r "$src_inc/vk_video" "$VK_INC_STAGE/"
    echo "Staged Vulkan-Hpp headers from $src_inc into $VK_INC_STAGE"
    break
  fi
done
if [[ ! -f "$VK_INC_STAGE/vulkan/vulkan.hpp" ]]; then
  echo "ERROR: vulkan/vulkan.hpp not found in VULKAN_SDK or /usr/include." >&2
  exit 1
fi

HOST_EXTRA_ARGS=(
  "-DVulkan_INCLUDE_DIR=${VK_INC_STAGE}"
  "-DVulkan_GLSLC_EXECUTABLE=${GLSLC_BIN}"
  "-DCMAKE_CXX_FLAGS=-I${VK_INC_STAGE}"
)

# Note: GGML_BACKEND_DL=ON + GGML_CPU_ALL_VARIANTS=ON keeps ARM64 CPU SIMD kernels
# (dotprod, i8mm, sme2) alongside libggml-vulkan.so for seamless runtime fallback.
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
  -DGGML_LLAMAFILE=OFF \
  -DGGML_BACKEND_DL=ON \
  -DGGML_CPU_ALL_VARIANTS=ON \
  -DGGML_VULKAN=ON \
  -DLLAMA_OPENSSL=OFF \
  -DLLAMA_BUILD_BORINGSSL=ON \
  -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_EXAMPLES=OFF \
  -DLLAMA_BUILD_SERVER=ON \
  "${HOST_EXTRA_ARGS[@]}"

cmake --build "$BUILD_DIR" --target llama-server -j "$(nproc)"

rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR"

cp "$BUILD_DIR/bin/llama-server" "$OUT_DIR/libllama_server.so"
chmod 0755 "$OUT_DIR/libllama_server.so"

while IFS= read -r -d '' so_file; do
  cp -L "$so_file" "$OUT_DIR/$(basename "$so_file")"
  chmod 0755 "$OUT_DIR/$(basename "$so_file")"
done < <(find "$BUILD_DIR/bin" -maxdepth 2 \( -type f -o -type l \) -name '*.so*' -print0)

# Ensure NDK libc++_shared.so is bundled when dynamically linked.
LIBCXX="${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so"
if [[ -f "$LIBCXX" && ! -f "$OUT_DIR/libc++_shared.so" ]]; then
  cp "$LIBCXX" "$OUT_DIR/libc++_shared.so"
  chmod 0755 "$OUT_DIR/libc++_shared.so"
fi

echo "Staged Vulkan engine files in $OUT_DIR:"
ls -lh "$OUT_DIR"
