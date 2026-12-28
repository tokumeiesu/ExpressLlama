# Notice — ExpressLlama Diffusion Engine Plugin

This plugin packages Android ARM64 binaries built from [`leejet/stable-diffusion.cpp`](https://github.com/leejet/stable-diffusion.cpp) under the **MIT License**.
It is built as an independent APK (`io.github.tokumeiesu.expressllama.engine.sd`) invoked via `execve()` by ExpressLlama's `DiffusionRunner`, allowing automatic LLM RAM swap/sleep and restore around image generation.
