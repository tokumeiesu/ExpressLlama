#!/usr/bin/env bash
set -euo pipefail

# Repackages an official ggml-org/llama.cpp Android Snapdragon release tarball
# into engine-plugin-snapdragon/src/main/jniLibs/arm64-v8a/ for W^X-compliant execve().
#
# Usage:
#   ./scripts/package_snapdragon_plugin.sh <path-to-snapdragon.tar.gz> [output-jnilibs-dir]

TARBALL="${1:?Usage: $0 <snapdragon.tar.gz> [output-jnilibs-dir]}"
OUT_DIR="${2:-engine-plugin-snapdragon/src/main/jniLibs/arm64-v8a}"

if [[ ! -f "$TARBALL" ]]; then
  echo "ERROR: tarball not found: $TARBALL" >&2
  exit 1
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "Extracting $TARBALL ..."
tar -xzf "$TARBALL" -C "$TMP_DIR"

rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR"

# Locate llama-server regardless of whether tarball uses bin/ subdirectory or flat layout.
SERVER_BIN="$(find "$TMP_DIR" -type f -name 'llama-server' | head -n 1 || true)"
if [[ -z "$SERVER_BIN" ]]; then
  echo "ERROR: llama-server binary not found inside $TARBALL" >&2
  find "$TMP_DIR" -maxdepth 4 -ls >&2
  exit 1
fi

cp "$SERVER_BIN" "$OUT_DIR/libllama_server.so"
chmod 0755 "$OUT_DIR/libllama_server.so"
echo "Staged llama-server -> $OUT_DIR/libllama_server.so"

# Copy all shared libraries (libllama*.so, libggml*.so, libggml-opencl.so,
# libggml-hexagon.so, libggml-htp-v73/v75/v79/v81.so, libc++_shared.so, etc.).
while IFS= read -r -d '' so_file; do
  base="$(basename "$so_file")"
  cp "$so_file" "$OUT_DIR/$base"
  chmod 0755 "$OUT_DIR/$base"
done < <(find "$TMP_DIR" -type f -name '*.so*' -print0)

# Follow symlinks if upstream packaged versioned .so symlinks (e.g., libfoo.so -> libfoo.so.0).
while IFS= read -r -d '' so_link; do
  base="$(basename "$so_link")"
  if [[ ! -e "$OUT_DIR/$base" ]]; then
    cp -L "$so_link" "$OUT_DIR/$base"
    chmod 0755 "$OUT_DIR/$base"
  fi
done < <(find "$TMP_DIR" -type l -name '*.so*' -print0)

echo "Packaged files in $OUT_DIR:"
ls -lh "$OUT_DIR"

# Verify 16 KB ELF LOAD alignment (Android 15+ compatibility report) and dynamic deps.
if command -v readelf >/dev/null 2>&1; then
  ALIGN_OK=true
  for f in "$OUT_DIR"/*.so; do
    [[ -f "$f" ]] || continue
    # Skip Hexagon DSP skel ELF files if readelf flags non-AArch64; inspect AArch64 host libs.
    MACHINE="$(readelf -h "$f" 2>/dev/null | awk '/Machine:/ {print $2, $3}' || true)"
    if [[ "$MACHINE" != *"AArch64"* ]]; then
      echo "  [DSP/non-AArch64] $(basename "$f") ($MACHINE)"
      continue
    fi
    MIN_ALIGN="$(readelf -lW "$f" 2>/dev/null | awk '$1 == "LOAD" {print $NF}' | while read -r a; do [[ "$a" == 0x* ]] && printf '%d %s\n' "$((a))" "$a"; done | sort -n | head -n 1 | awk '{print $2}' || true)"
    if [[ -n "$MIN_ALIGN" && "$MIN_ALIGN" == 0x* ]]; then
      ALIGN_DEC=$((MIN_ALIGN))
      if (( ALIGN_DEC < 16384 )); then
        echo "  [WARN 4KB] $(basename "$f") LOAD align=$MIN_ALIGN (< 0x4000)"
        ALIGN_OK=false
      else
        echo "  [OK 16KB+] $(basename "$f") LOAD align=$MIN_ALIGN"
      fi
    fi
  done
  echo "=== libllama_server.so NEEDED ==="
  readelf -d "$OUT_DIR/libllama_server.so" | grep NEEDED || true
  if [[ "$ALIGN_OK" == "true" ]]; then
    echo "PAGE_SIZE_16K=true"
  else
    echo "PAGE_SIZE_16K=false"
  fi
fi

# Sanity check HTP skeleton presence for Snapdragon 8 Elite (v79) and siblings.
for arch in v73 v75 v79 v81 v85; do
  if [[ -f "$OUT_DIR/libggml-htp-${arch}.so" ]]; then
    echo "Found Hexagon HTP skeleton: libggml-htp-${arch}.so"
  else
    echo "WARNING: libggml-htp-${arch}.so not present in tarball"
  fi
done
