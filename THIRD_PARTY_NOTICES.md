# Third-Party Notices & License Provenance

The distributed **ExpressLlama** application APK is licensed under the **GNU General Public License v3.0 or later (GPL-3.0-or-later)** (see [LICENSE](LICENSE)) because it directly embeds GPL-3.0-or-later components from **DroidDeck** (compatible one-way with Apache-2.0 and MIT source code).

## 1. ExpressLlama Original Code
- License: **Apache-2.0** (combined work distributed under **GPL-3.0-or-later**)
- Modules: `app/`, `core-model/`, `core-hf/`, `core-agent/`, `core-runtime/`, `core-updater/`

## 2. DroidDeck Embedded Linux Runtime & Wayland Compositor
- Upstream: <https://github.com/Droid-Deck/DroidDeck>
- License: **GPL-3.0-or-later**
- Embedded paths:
  - `app/src/main/cpp/droiddeck/` (`waylandcomp`, `wayland-server`, `adrenotools`, `ddexec`, `gpuclock`, `gpuload/src`, `shaders`)
  - `app/src/main/java/com/droiddeck/launcher/wayland/WaylandCompositor.java`
  - `app/src/main/jniLibs/arm64-v8a/libffi.so`
  - `app/src/main/assets/wayland/keymap.xkb`
  - `third_party/droiddeck-proot/` (all 32 PRoot patches, headers, and build recipe)
  - `app/src/main/kotlin/io/github/tokumeiesu/expressllama/linux/DroidDeckDesktopInstaller.kt` (adapted installer logic fetching DroidDeck's official `linuxfs-ubuntu.json` and `desktop-pack.json`)
- See `third_party/droiddeck-proot/PATCHES.md` for full PRoot patch details.

## 3. stable-diffusion.cpp (`diffusion.cpp`)
- Upstream: <https://github.com/leejet/stable-diffusion.cpp>
- License: **MIT**
- Pinned commit: `third_party/stable-diffusion.env` (automatically tracked at the same cadence as `llama.cpp`)
- Build script: `scripts/build_embedded_sd.sh` (compiled directly into `app/src/main/jniLibs/arm64-v8a/libsd_cli.so`)

## 4. llama.cpp
- Upstream: <https://github.com/ggml-org/llama.cpp>
- License: **MIT**
- Repackaged separately via `.github/workflows/sync-llama-cpp.yml` into engine plugins (`engine-snapdragon-*`, `engine-vulkan-*`).

## 5. whisper.cpp
- Upstream: <https://github.com/ggml-org/whisper.cpp>
- License: **MIT**
- Pinned commit: `third_party/whisper.env` (automatically tracked at the same cadence as `llama.cpp`)
- Build script: `scripts/build_embedded_whisper.sh` (compiled directly into `app/src/main/jniLibs/arm64-v8a/libwhisper_cli.so`)

## 6. MobiInfer-Android (Non-Commercial Runtime Optimizations)
- Upstream: <https://github.com/IPADS-SAI/Mobiinfer-Android>
- Copyright 2026 Erhu Feng / IPADS-SAI
- License: **Apache-2.0 + Non-Commercial Additional Terms** (ExpressLlama is distributed strictly for non-commercial personal/research/evaluation use; commercial use requires a separate agreement with the MobiInfer-Android copyright holder).
- Incorporated runtime techniques: adaptive elastic MoE window/chunk-paging environment controls (`LLAMA_MOE_IO_THREADS`, `LLAMA_MOE_AUTO_WINDOW`, `LLAMA_MOE_DYNAMIC_WINDOW`, `LLAMA_MOE_CHUNK_PAGING`), cumulative speculative `p_min` pruning on lazy MoE models, `q8_0` KV cache policy on long contexts, `--direct-io` / `--no-repack` selection, and conservative RAM overflow budgeting.
