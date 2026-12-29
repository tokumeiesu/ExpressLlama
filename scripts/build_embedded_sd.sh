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

BACKENDS_LIST=("cpu")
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
    BACKENDS_LIST=("vulkan" "cpu")
    EXTRA_ARGS+=(
      "-DSD_VULKAN=ON"
      "-DVulkan_INCLUDE_DIR=${VK_INC_STAGE}"
      "-DVulkan_GLSLC_EXECUTABLE=${GLSLC_BIN}"
      "-DCMAKE_CXX_FLAGS=-I${VK_INC_STAGE}"
    )
  fi
fi

cmake -S "$SRC_DIR" -B "$BUILD_DIR/vk" -G Ninja \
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

cmake --build "$BUILD_DIR/vk" --target sd-cli -j "$(nproc)"

mkdir -p "$OUT_DIR" "$(dirname "$META_OUT")"

SD_CLI="$(find "$BUILD_DIR/vk" -type f \( -name 'sd-cli' -o -name 'sd' \) | head -n 1 || true)"
if [[ -z "$SD_CLI" ]]; then
  echo "ERROR: sd-cli binary not found under $BUILD_DIR/vk" >&2
  exit 1
fi

STRIP="${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
READELF="${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"
cp "$SD_CLI" "$OUT_DIR/libsd_cli.so"
chmod 0755 "$OUT_DIR/libsd_cli.so"
if [[ -x "$STRIP" ]]; then
  "$STRIP" --strip-unneeded "$OUT_DIR/libsd_cli.so" || true
fi

# Optional Adreno OpenCL backend (mirroring sdcpp-on-android-main's libsdopenCL.so).
# Links against Khronos OpenCL-ICD-Loader at build time ONLY; we never package the stub
# libOpenCL.so into the APK so runtime resolves the real /vendor/lib64/libOpenCL.so.
if [[ "${BUILD_OPENCL:-0}" == "1" ]]; then
  echo "== Building OpenCL sd-cli (libsd_opencl_cli.so) for Qualcomm Adreno =="
  OCL_HDR_DIR="$BUILD_DIR/OpenCL-Headers"
  OCL_ICD_DIR="$BUILD_DIR/OpenCL-ICD-Loader"
  OCL_INC_STAGE="$BUILD_DIR/ocl-inc"
  OCL_ICD_BUILD="$BUILD_DIR/ocl-icd-build"
  mkdir -p "$OCL_INC_STAGE"
  git clone --depth 1 https://github.com/KhronosGroup/OpenCL-Headers.git "$OCL_HDR_DIR"
  git clone --depth 1 https://github.com/KhronosGroup/OpenCL-ICD-Loader.git "$OCL_ICD_DIR"
  cp -r "$OCL_HDR_DIR/CL" "$OCL_INC_STAGE/"
  cmake -S "$OCL_ICD_DIR" -B "$OCL_ICD_BUILD" -G Ninja \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="${ANDROID_NDK}/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-28 \
    -DANDROID_STL=c++_shared \
    -DOPENCL_ICD_LOADER_HEADERS_DIR="$OCL_INC_STAGE"
  cmake --build "$OCL_ICD_BUILD" -j "$(nproc)"
  OCL_STUB_LIB="$(find "$OCL_ICD_BUILD" -type f -name 'libOpenCL.so*' | sort | head -n 1 || true)"
  if [[ -z "$OCL_STUB_LIB" ]]; then
    echo "ERROR: Built libOpenCL.so not found under $OCL_ICD_BUILD" >&2
    exit 1
  fi
  cmake -S "$SRC_DIR" -B "$BUILD_DIR/opencl" -G Ninja \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="${ANDROID_NDK}/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-28 \
    -DCMAKE_INSTALL_RPATH='$ORIGIN' \
    -DCMAKE_BUILD_WITH_INSTALL_RPATH=ON \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
    -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
    -DCMAKE_C_FLAGS="-I${OCL_INC_STAGE}" \
    -DCMAKE_CXX_FLAGS="-I${OCL_INC_STAGE}" \
    -DGGML_NATIVE=OFF \
    -DGGML_OPENMP=OFF \
    -DSD_BUILD_SHARED_LIBS=OFF \
    -DBUILD_SHARED_LIBS=OFF \
    -DSD_VULKAN=OFF \
    -DSD_OPENCL=ON \
    -DOpenCL_INCLUDE_DIR="${OCL_INC_STAGE}" \
    -DOpenCL_LIBRARY="${OCL_STUB_LIB}"
  cmake --build "$BUILD_DIR/opencl" --target sd-cli -j "$(nproc)"
  SD_OCL_CLI="$(find "$BUILD_DIR/opencl" -type f \( -name 'sd-cli' -o -name 'sd' \) | head -n 1 || true)"
  if [[ -z "$SD_OCL_CLI" ]]; then
    echo "ERROR: OpenCL sd-cli binary not found under $BUILD_DIR/opencl" >&2
    exit 1
  fi
  cp "$SD_OCL_CLI" "$OUT_DIR/libsd_opencl_cli.so"
  chmod 0755 "$OUT_DIR/libsd_opencl_cli.so"
  if command -v patchelf >/dev/null 2>&1; then
    if [[ -x "$READELF" ]] && "$READELF" -d "$OUT_DIR/libsd_opencl_cli.so" | grep -q 'libOpenCL\.so\.1'; then
      patchelf --replace-needed libOpenCL.so.1 libOpenCL.so "$OUT_DIR/libsd_opencl_cli.so"
    fi
  fi
  if [[ -x "$STRIP" ]]; then
    "$STRIP" --strip-unneeded "$OUT_DIR/libsd_opencl_cli.so" || true
  fi
  if [[ -x "$READELF" ]]; then
    echo "== libsd_opencl_cli.so DT_NEEDED =="
    "$READELF" -d "$OUT_DIR/libsd_opencl_cli.so" | grep NEEDED || true
  fi
  BACKENDS_LIST=("opencl" "${BACKENDS_LIST[@]}")
fi

LIBCXX="${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so"
if [[ -f "$LIBCXX" && ! -f "$OUT_DIR/libc++_shared.so" ]]; then
  cp "$LIBCXX" "$OUT_DIR/libc++_shared.so"
  chmod 0755 "$OUT_DIR/libc++_shared.so"
fi

BACKENDS_JSON="["
for i in "${!BACKENDS_LIST[@]}"; do
  [[ "$i" -gt 0 ]] && BACKENDS_JSON+=","
  BACKENDS_JSON+="\"${BACKENDS_LIST[$i]}\""
done
BACKENDS_JSON+="]"

SHORT_SHA="$(git -C "$SRC_DIR" rev-parse --short HEAD 2>/dev/null || echo unknown)"
FULL_SHA="$(git -C "$SRC_DIR" rev-parse HEAD 2>/dev/null || echo unknown)"
cat > "$META_OUT" <<EOF
{
  "versionTag": "sd-${SHORT_SHA}",
  "commit": "${FULL_SHA}",
  "backends": ${BACKENDS_JSON},
  "embedded": true
}
EOF

ls -lh "$OUT_DIR"/libsd*.so "$META_OUT"
