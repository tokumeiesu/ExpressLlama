# ExpressLlama

Apache-2.0 licensed, **Material 3 Expressive** Android local LLM chat app built on top of official [`ggml-org/llama.cpp`](https://github.com/ggml-org/llama.cpp) (`llama-server`), designed for zero-Termux usability on **Snapdragon 8 Elite (16 GB)** and **ARM Mali / Immortalis / Tensor** devices.

## Features

- **Material 3 Expressive UI** (`MaterialExpressiveTheme`, `MotionScheme.expressive()`, `LoadingIndicator`, `LinearWavyProgressIndicator`, Dynamic Color) — PocketPal-style native Jetpack Compose experience with zero terminal feel.
- **Always-fresh `llama.cpp` via GitHub Releases Plugin APKs**
  - Separates the UI APK (`app`) from engine Plugin APKs (`engine-plugin-snapdragon` & `engine-plugin-vulkan`) so `targetSdk 36` W^X compliance is preserved without root or `targetSdk 28` downgrades.
  - In-app update notification banner guides users to **Install unknown apps** (`REQUEST_INSTALL_PACKAGES` / `ACTION_MANAGE_UNKNOWN_APP_SOURCES`), verifies **SHA-256 + matching signing certificate**, and installs via `PackageInstaller`.
  - Daily GitHub Actions CI (`sync-llama-cpp.yml`) automatically:
    - Repackages official `llama-b*-bin-android-arm64-snapdragon.tar.gz` (**Hexagon HTP v73/v75/v79/v81 + Adreno OpenCL + ARM64 CPU**).
    - Cross-compiles `GGML_VULKAN=ON` using **LunarG Vulkan SDK `glslc`** (supporting **ARM Mali / Immortalis / Google Tensor / Adreno Vulkan** while avoiding NDK's older `shaderc v2022.3` coopmat build issue).
- **Automatic Acceleration Selection (No Benchmark Button)**
  - Silently probes `--list-devices` once per engine install/update and automatically picks the newest compatible technology:
    - Speculative decoding priority: **`DFlash2` > `DFlash` > `DSpark` > `MTP` (embedded or sidecar) > `none`**
    - Snapdragon 8 Elite (SM8750 / 16 GB): **`Hexagon NPU (v79)`** for `Q4_0` / `Q8_0` / `MXFP4` (auto layer-split `HTP0:0..3` above 3.0 GiB to respect HTP's ~3.5 GiB per-session VA limit); **`Adreno OpenCL`** for `UD-*` / `K`-quant / `I`-quant mixed models (omits forced `cache_type_k/v` to avoid known OpenCL init crashes).
    - ARM Mali / Immortalis / Google Tensor: **`Vulkan0`** (with automatic `GGML_VK_DISABLE_COOPMAT=1` workaround for Mali).
    - Silent auto-fallback memory if an accelerator or draft model fails to initialize.
    - Manual overrides remain available in Settings / per-model options.
- **Built-in Hugging Face Search & Auto-Sidecar Download**
  - Searches GGUF models directly and resolves sidecars in 3 stages: same-repo (`mmproj`, `mtp-*`, `*DFlash*`), HTTP `Range` GGUF header probing for embedded MTP (`nextn_predict_layers`), and cross-repo / curated `sidecar-index.json` lookup for **DFlash2 / DFlash / MTP**.
  - Groups sharded GGUFs (`*-00001-of-0000N.gguf`) and downloads everything resumable straight into the shared directory.
- **Shared, Non-Root Model Storage**
  - Default directory: **`/storage/emulated/0/Download/ExpressLlama/models`** (configurable in Settings).
  - Accessible without root from file managers, Termux, PocketPal, ChatterUI, and PC USB MTP. Uses `MANAGE_EXTERNAL_STORAGE` for zero-copy direct POSIX `mmap` / `dio` / `--lazy-mode` loading.

## Module Layout

- `:core-model` — Pure Kotlin/JVM domain models, allocation-safe GGUF v2/v3 header parser (file + HTTP `Range`), `StoragePaths`, and `AutoAcceleratorSelector` (+ JUnit tests)
- `:core-hf` — Pure Kotlin/JVM Hugging Face Hub API client & 3-stage sidecar resolver (+ MockWebServer tests)
- `:core-updater` — GitHub Releases manifest checker, SHA-256 + signing cert verifier, unknown-sources permission helper, `PackageInstaller` session manager
- `:core-runtime` — `HardwareDetector`, `EnginePluginLocator`, `LlamaServerProcessManager`, `OpenAiSseClient`, `SharedModelScanner`
- `:engine-plugin-snapdragon` — Thin Plugin APK (`extractNativeLibs="true"`, `libcdsprpc.so`) carrying Hexagon NPU + Adreno OpenCL + CPU `libllama_server.so`
- `:engine-plugin-vulkan` — Thin Plugin APK (`extractNativeLibs="true"`) carrying Vulkan (Mali / Adreno / Tensor) + CPU `libllama_server.so`
- `:app` — Material 3 Expressive Compose UI, Hilt, DataStore, foreground inference service, resumable batch downloader

## GitHub Actions Signing Secrets

To enable seamless certificate-matched in-app updates between the main app and engine plugin APKs, configure these repository secrets:

- `KEYSTORE_BASE64` — Base64-encoded release `.jks` keystore
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

> Note: `material3` is currently pinned to `1.5.0-alpha17` (`minCompileSdk=35`, `minAGP=8.6.0`) to unlock full Material 3 Expressive APIs on `compileSdk 36` / AGP `8.13.2`. Upgrading to `material3:1.5.0` stable is straightforward once moving to `compileSdk 37` and AGP `9.1+`.

## Local Build & Test

```bash
./gradlew :core-model:test :core-hf:test :app:assembleDebug
```

## License

Licensed under the [Apache License 2.0](LICENSE).
