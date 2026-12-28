# ExpressLlama
<img width="3040" height="1904" alt="1211" src="https://github.com/user-attachments/assets/52e1b74b-b57a-4e8e-85fa-dd760b19836c" />

**日本語** | English below

**ExpressLlama** は、最新の [`ggml-org/llama.cpp`](https://github.com/ggml-org/llama.cpp)（`llama-server`）をバックエンドに採用した、**Apache-2.0** ライセンスの **Material 3 Expressive** Android ローカル LLM チャットアプリです。  
**Snapdragon 8 Elite (16 GB)**（Hexagon **v79** NPU / Adreno **830** OpenCL / Oryon CPU）を第一ターゲットとしつつ、**ARM Mali / Immortalis / Google Tensor GPU（Vulkan）** にも自動対応します。

- リポジトリ: https://github.com/tokumeiesu/ExpressLlama
- ライセンス: [Apache License 2.0](LICENSE)

## 主な特徴（日本語）

- **Material 3 Expressive UI（脱 Termux）**: PocketPal のような洗練されたチャット体験（`MaterialExpressiveTheme`, `MotionScheme.expressive()`, `LoadingIndicator`, `LinearWavyProgressIndicator`, Dynamic Color）。Room による複数会話セッション永続化、ネイティブ Compose Markdown + コードブロック 1 タップコピー、`<think>` 思考ログ自動分離対応。
- **常に最新の `llama.cpp` をアプリ内更新（GitHub Releases）**:
  - 本体 APK と **エンジン Plugin APK**（`engine-plugin-snapdragon` / `engine-plugin-vulkan`）を分離し、`targetSdk 36` の W^X 制限を回避しながら公式 `llama-server` を安全に `execve` 実行。
  - アプリ内更新バナー＋WorkManager（12時間ごとの定期通知）→「提供元不明なアプリのインストール」許可画面へ誘導 → SHA-256 & 署名証明書一致検証 → `PackageInstaller` で更新。
  - GitHub Actions（[sync-llama-cpp.yml](.github/workflows/sync-llama-cpp.yml)）が 1 日 2 回 `ggml-org/llama.cpp` を監視し、Snapdragon 公式 tarball の再パッケージ（16 KB ELF アライメント検証付き）および **LunarG Vulkan SDK `glslc`** による Vulkan/Mali クロスビルドを自動リリース。
- **自動最適化（手動ベンチマークボタン不要）**:
  - 初回／エンジン更新時にサイレント `--list-devices` プローブを実行し、端末 × 量子化 × サイドカーから最新構成を自動選択。
  - 投機デコード優先順: **`DFlash2` > `DFlash` > `DSpark` > `MTP`（同梱型・別ファイル型） > `none`**
  - Snapdragon 8 Elite (16 GB): `Q4_0`/`Q8_0`/`MXFP4` で **Hexagon NPU v79**（3.0 GiB 超は `HTP0:0..3` 自動レイヤー分割）、`UD-*`/`K`-quant で **Adreno OpenCL**（初期化クラッシュ回避のため `ctk/ctv` 非強制）。
  - ARM Mali / Immortalis / Google Tensor: **Vulkan0**（Mali は `GGML_VK_DISABLE_COOPMAT=1` 自動回避）。
  - 初期化失敗時の自動フォールバック学習＋エンジン更新時の自動リセット（設定画面から手動オーバーライド・履歴リセット・診断レポートコピーも可能）。
- **Hugging Face 内蔵検索 & サイドカー自動同時 DL**:
  - 同一リポ（`mmproj`, `mtp-*`, `*DFlash*`）、HTTP `Range` ヘッダーによる同梱 MTP 判定、外部リポ／`sidecar-index.json` からの **DFlash2 / DFlash / MTP** 自動解決。
  - 分割 GGUF 集約、レジューム（一時停止・再開・リトライ）、Wi-Fi 限定、空き容量事前チェック。
- **汎用共有ディレクトリ（root 不要）**:
  - 既定保存先: **`/storage/emulated/0/Download/ExpressLlama/models`**（ファイラ・Termux・PocketPal・PC USB MTP から直接アクセス可。追加スキャンフォルダ登録対応）。
- **OpenAI 互換ローカル API（任意）**: 既定は `127.0.0.1:18080`、設定で LAN 公開（自動生成 Bearer API キー必須）に切替可。

## Keystore & GitHub Actions Secrets

本体 APK とエンジン Plugin APK の署名証明書を一致させると、アプリ内更新時の改ざん防止検証がフル機能します。

```bash
keytool -genkeypair -v -keystore expressllama-release.jks \
  -alias expressllama -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 expressllama-release.jks > keystore.b64
```

GitHub リポジトリの **Settings → Secrets and variables → Actions** に以下を登録してください（未設定時はデバッグ署名にフォールバックします）：

- `KEYSTORE_BASE64`（`keystore.b64` の内容）
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`（例: `expressllama`）
- `KEY_PASSWORD`

## Obtainium での外部更新設定（任意）

| 対象 | URL | タグフィルタ正規表現 |
| :--- | :--- | :--- |
| 本体アプリ | `https://github.com/tokumeiesu/ExpressLlama` | `^app-v` |
| Snapdragon エンジン | `https://github.com/tokumeiesu/ExpressLlama` | `^engine-snapdragon-b` |
| Vulkan エンジン（Mali / Adreno / Tensor） | `https://github.com/tokumeiesu/ExpressLlama` | `^engine-vulkan-b` |

---

## English Overview

ExpressLlama is an **Apache-2.0**, **Material 3 Expressive** native Android LLM chat app wrapping official `ggml-org/llama.cpp` (`llama-server`) via W^X-compliant Plugin APKs (`engine-plugin-snapdragon` for **Hexagon HTP v73/v75/v79/v81 + Adreno OpenCL + CPU**, and `engine-plugin-vulkan` compiled with LunarG Vulkan SDK `glslc` for **ARM Mali / Immortalis / Google Tensor / Adreno Vulkan**).

### Module Layout

- `:core-model` — Pure Kotlin/JVM domain models, allocation-safe GGUF v2/v3 header reader (file + HTTP `Range`), `StoragePaths`, `ReasoningParser`, and `AutoAcceleratorSelector`
- `:core-hf` — Hugging Face Hub API client & 3-stage automatic sidecar resolver (`DFlash2` / `DFlash` / `DSpark` / `MTP` / `mmproj`)
- `:core-updater` — GitHub Releases manifest updater with SHA-256 + signing-certificate verification, unknown-sources permission flow, and `PackageInstaller`
- `:core-runtime` — `HardwareDetector`, `EnginePluginLocator`, `LlamaServerProcessManager`, `OpenAiSseClient`, `SharedModelScanner`
- `:engine-plugin-snapdragon` / `:engine-plugin-vulkan` — Thin W^X-compliant Plugin APKs (`extractNativeLibs="true"`)
- `:app` — Jetpack Compose M3 Expressive UI, Room multi-session chat persistence, native Markdown renderer, WorkManager update notifications, resumable shared-storage downloads

### Local Build & Test

```bash
./gradlew :core-model:test :core-hf:test :app:assembleDebug
```

> Note: `material3` is pinned to `1.5.0-alpha17` (`minCompileSdk=35`, `minAGP=8.6.0`) to unlock full Material 3 Expressive APIs on `compileSdk 36` / AGP `8.13.2`. Moving to `material3:1.5.0` stable requires `compileSdk 37` and AGP `9.1+`.
