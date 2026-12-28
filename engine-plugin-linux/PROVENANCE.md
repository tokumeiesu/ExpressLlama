# Provenance & Licensing — ExpressLlama Linux Engine Plugin

This standalone APK module (`io.github.tokumeiesu.expressllama.engine.linux`) is licensed under the **GNU General Public License v3.0 or later (GPL-3.0-or-later)**. See [LICENSE](LICENSE).

## Separation from ExpressLlama Main App
The main ExpressLlama application (`app`, `core-model`, `core-hf`, `core-agent`, `core-runtime`, `core-updater`) remains licensed under the **Apache License 2.0**. This plugin is built and distributed as a separate APK communicating solely over standard Android IPC (`ContentProvider` / `Bundle`), keeping the two works cleanly separable under GPL-3.0 §5 ("Aggregate").

## Upstream Source Cited Verbatim / Adapted
Source archive: `DroidDeck-main` (`https://github.com/Droid-Deck/DroidDeck`), **Copyright (C) 2026 DroidDeck contributors** (GPL-3.0).

Modified/integrated on: **2026-12-28**

Files copied verbatim from DroidDeck:
- `LICENSE` ← `DroidDeck-main/LICENSE` (GPL-3.0)
- `ubuntu-base.env` ← `DroidDeck-main/tools/ubuntu/base.env`
- `proot/build.sh`, `proot/source.env`, `proot/PATCHES.md`, `proot/*.h`, `proot/patches/*.patch` ← `DroidDeck-main/tools/proot/*`

Files adapted from DroidDeck (original notices preserved, modified for ExpressLlama headless AI agent IPC):
- `src/main/kotlin/io/github/tokumeiesu/expressllama/engine/linux/DroidDeckGuestRunner.kt`
  ← adapted from `app/src/main/java/com/droiddeck/launcher/runtime/LinuxRuntime.java` and `GuestCommand.kt`
- `src/main/kotlin/io/github/tokumeiesu/expressllama/engine/linux/LinuxBridgeProvider.kt`
  ← inspired by `app/src/main/java/com/droiddeck/launcher/agent/AgentBridgeProvider.kt` (caller-restricted IPC for `io.github.tokumeiesu.expressllama`)

## Corresponding Source
Full source code for this plugin, including the PRoot build scripts and patches above, is distributed in the same repository and release artifacts as the plugin APK (`https://github.com/tokumeiesu/ExpressLlama`).
