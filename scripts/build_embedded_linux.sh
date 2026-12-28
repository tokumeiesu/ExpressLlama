#!/usr/bin/env bash
set -euo pipefail

# Builds embedded DroidDeck Linux runtime + Wayland compositor directly into app/src/main/jniLibs/arm64-v8a/.
OUT_DIR="${1:-app/src/main/jniLibs/arm64-v8a}"
: "${ANDROID_NDK:?ANDROID_NDK must be set}"

mkdir -p "$OUT_DIR"
OUT_DIR="$(cd "$OUT_DIR" && pwd)"

echo "=== [1/2] Building DroidDeck-patched PRoot + loader ==="
chmod +x third_party/droiddeck-proot/build.sh
NDK="$ANDROID_NDK" ./third_party/droiddeck-proot/build.sh "$OUT_DIR"

echo "=== [2/2] Building DroidDeck Wayland compositor + adrenotools + ddexec ==="
BUILD_DIR="$(mktemp -d)"
trap 'rm -rf "$BUILD_DIR"' EXIT

cmake -S app/src/main/cpp/droiddeck -B "$BUILD_DIR" -G Ninja \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_TOOLCHAIN_FILE="${ANDROID_NDK}/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-28 \
  -DCMAKE_LIBRARY_OUTPUT_DIRECTORY="$BUILD_DIR/out" \
  -DCMAKE_RUNTIME_OUTPUT_DIRECTORY="$BUILD_DIR/out" \
  -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
  -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384"

cmake --build "$BUILD_DIR" -j "$(nproc)"

STRIP="${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
for so in "$BUILD_DIR"/out/*.so; do
  [[ -f "$so" ]] || continue
  base="$(basename "$so")"
  cp -L "$so" "$OUT_DIR/$base"
  chmod 0755 "$OUT_DIR/$base"
  if [[ -x "$STRIP" && "$base" != "libddexec.so" ]]; then
    "$STRIP" --strip-unneeded "$OUT_DIR/$base" || true
  fi
done

ls -lh "$OUT_DIR"
