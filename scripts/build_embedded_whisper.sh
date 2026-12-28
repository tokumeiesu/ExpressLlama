#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles ggml-org/whisper.cpp (whisper-cli) directly into app/src/main/jniLibs/arm64-v8a/
# with static linking + llvm-strip for offline Japanese/English voice input inside ExpressLlama.
# Writes app/src/main/assets/whisper-engine-meta.json alongside the binary.

SRC_DIR="${1:?Usage: $0 <whisper-cpp-src-dir> [output-jnilibs-dir] [meta-json-path]}"
OUT_DIR="${2:-app/src/main/jniLibs/arm64-v8a}"
META_OUT="${3:-app/src/main/assets/whisper-engine-meta.json}"

: "${ANDROID_NDK:?ANDROID_NDK must be set}"

BUILD_DIR="$(mktemp -d)"
trap 'rm -rf "$BUILD_DIR"' EXIT

cmake -S "$SRC_DIR" -B "$BUILD_DIR" -G Ninja \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_TOOLCHAIN_FILE="${ANDROID_NDK}/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-28 \
  -DCMAKE_INSTALL_RPATH='$ORIGIN' \
  -DCMAKE_BUILD_WITH_INSTALL_RPATH=ON \
  -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
  -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
  -DBUILD_SHARED_LIBS=OFF \
  -DGGML_NATIVE=OFF \
  -DGGML_OPENMP=OFF \
  -DWHISPER_BUILD_TESTS=OFF \
  -DWHISPER_BUILD_EXAMPLES=ON \
  -DWHISPER_BUILD_SERVER=OFF \
  -DWHISPER_SDL2=OFF

cmake --build "$BUILD_DIR" --target whisper-cli -j "$(nproc)"

mkdir -p "$OUT_DIR" "$(dirname "$META_OUT")"

WHISPER_CLI="$(find "$BUILD_DIR" -type f -name 'whisper-cli' | head -n 1 || true)"
if [[ -z "$WHISPER_CLI" ]]; then
  echo "ERROR: whisper-cli binary not found under $BUILD_DIR" >&2
  exit 1
fi

STRIP="${ANDROID_NDK}/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
cp "$WHISPER_CLI" "$OUT_DIR/libwhisper_cli.so"
chmod 0755 "$OUT_DIR/libwhisper_cli.so"
if [[ -x "$STRIP" ]]; then
  "$STRIP" --strip-unneeded "$OUT_DIR/libwhisper_cli.so" || true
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
  "versionTag": "whisper-${SHORT_SHA}",
  "commit": "${FULL_SHA}",
  "backends": ["cpu"],
  "embedded": true
}
EOF

ls -lh "$OUT_DIR/libwhisper_cli.so" "$META_OUT"
