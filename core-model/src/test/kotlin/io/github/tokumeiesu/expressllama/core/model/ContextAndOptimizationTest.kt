package io.github.tokumeiesu.expressllama.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextAndOptimizationTest {
    private val sm8750p = HardwareProfile(
        socManufacturer = "QTI",
        socModel = "SM8750P",
        gpuVendor = GpuVendor.QUALCOMM_ADRENO,
        gpuName = "Adreno (TM) 830",
        htpArch = "v79",
        totalRamBytes = 15_890_000_000L,
        availableRamBytes = 9_000_000_000L,
        cpuCores = 8,
        supportsOpenCl = true,
        supportsVulkan = true,
        hexagonProbeOk = true,
        openClProbeOk = true,
    )

    @Test
    fun contextManager_estimatesCjkAndExpandsThenCompacts() {
        val jpTokens = ContextManager.estimateTokens("これは日本語のコンテキスト上限テストです。")
        assertTrue(jpTokens in 15..35)

        val settings = ContextSettings(selectedContextSize = 8192, autoExpand = true, autoCompact = true)
        val expanded = ContextManager.shouldAutoExpand(
            usedTokens = 7000,
            currentLimit = 8192,
            settings = settings,
            modelMaxContext = 131072,
            usableRamBytes = 12L * 1024 * 1024 * 1024,
            residentModelBytes = 4L * 1024 * 1024 * 1024,
        )
        assertNotNull(expanded)
        assertTrue(expanded!! > 8192)

        assertNull(
            ContextManager.shouldAutoExpand(
                usedTokens = 120000,
                currentLimit = 131072,
                settings = settings,
                modelMaxContext = 131072,
                usableRamBytes = 12L * 1024 * 1024 * 1024,
                residentModelBytes = 4L * 1024 * 1024 * 1024,
            ),
        )
        assertTrue(ContextManager.shouldAutoCompact(122000, 131072, settings, canExpandFurther = false))
    }

    @Test
    fun autoAccelerator_learnsFastestBackendAndUsesModernLlamaCppFlags() {
        val model = ModelAsset(
            id = "m-moe",
            displayName = "Qwen4-35B-A3B",
            repoId = "org/qwen4",
            primaryFilePath = "/models/qwen4.gguf",
            totalSizeBytes = 10L * 1024 * 1024 * 1024,
            quantLabel = "Q4_0",
            quantKind = GgufQuantKind.Q4_0,
            isMoe = true,
            expertCount = 256,
        )
        val caps = EngineCapabilities.parseHelpOutput(
            helpText = "--threads-batch --batch-size --ubatch-size --kv-unified --ctx-checkpoints --moe-cache-fit --slot-save-path --sleep-idle-seconds --spec-type draft-mtp,ngram-mod,ngram-simple",
            engineBuild = 13733,
        )
        val speedHistory = listOf(
            SpeedBenchmarkRecord("m-moe", BackendType.HEXAGON_HTP, "none", tokensPerSecond = 4.2),
            SpeedBenchmarkRecord("m-moe", BackendType.OPENCL_ADRENO, "none", tokensPerSecond = 21.5),
        )
        val cfg = AutoAcceleratorSelector.resolve(
            hardware = sm8750p,
            model = model,
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.SNAPDRAGON,
            engineCapabilities = caps,
            slotSaveDir = "/slots",
            sleepIdleSeconds = 120,
            speedHistory = speedHistory,
        )
        // Must learn from measured speed and pick OpenCL (21.5 tok/s) over HTP (4.2 tok/s)!
        assertEquals(BackendType.OPENCL_ADRENO, cfg.backend)
        assertTrue(cfg.cliArgs.contains("-tb") && cfg.cliArgs.contains("8"))
        assertTrue(cfg.cliArgs.contains("-b") && cfg.cliArgs.contains("-ub"))
        assertTrue(cfg.cliArgs.contains("--kv-unified"))
        assertTrue(cfg.cliArgs.contains("--ctx-checkpoints"))
        assertTrue(cfg.cliArgs.contains("--moe-cache-fit"))
        assertTrue(cfg.cliArgs.contains("--slot-save-path"))
        assertTrue(cfg.cliArgs.contains("--sleep-idle-seconds"))
        assertTrue(cfg.cliArgs.contains("--spec-type") && cfg.cliArgs.contains("ngram-mod"))
    }

    @Test
    fun autoAccelerator_disablesBrokenOpenClMoeIqGemmPathForIqQuantMoe() {
        val model = ModelAsset(
            id = "qwen4-iq2",
            displayName = "Qwen4-35B-A3B-Uncensored-AD-IQ2_XXS-00001-of-00002",
            repoId = "AtomicChat/Qwen4-35B-A3B-Uncensored-GGUF",
            primaryFilePath = "/models/qwen4.gguf",
            totalSizeBytes = 21L * 1024 * 1024 * 1024,
            quantLabel = "AD-IQ2_XXS",
            quantKind = GgufQuantKind.UD_MIXED,
            isMoe = true,
            expertCount = 256,
        )
        val cfg = AutoAcceleratorSelector.resolve(
            hardware = sm8750p,
            model = model,
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.SNAPDRAGON,
        )
        assertEquals(BackendType.OPENCL_ADRENO, cfg.backend)
        assertEquals("0", cfg.env["GGML_OPENCL_MOE_GEMM_IQ"])
    }

    @Test
    fun autoAccelerator_keepsMmprojByDefaultAndDefersOnlyDuringMemoryRetry() {
        val model = ModelAsset(
            id = "qwen4-tight",
            displayName = "Qwen4-35B-A3B-AD-IQ2_XXS",
            repoId = "org/qwen4",
            primaryFilePath = "/models/qwen4.gguf",
            totalSizeBytes = 21L * 1024 * 1024 * 1024,
            lazyDiskBytes = 10L * 1024 * 1024 * 1024, // ~11 GiB resident on ~14.8 GB device
            quantLabel = "AD-IQ2_XXS",
            quantKind = GgufQuantKind.I_QUANT,
            isMoe = true,
            expertCount = 256,
            sidecars = listOf(
                SidecarAsset(SidecarKind.MMPROJ, "/models/mmproj-BF16.gguf", "mmproj-BF16.gguf", 1_500_000_000L),
            ),
        )
        val caps = EngineCapabilities.parseHelpOutput("--ctx-checkpoints --mmproj --fit --load-mode --lazy-mode", 13733)

        // Default attempt maximizes RAM & keeps mmproj attached unless a retry explicitly skips it.
        val defaultCfg = AutoAcceleratorSelector.resolve(
            hardware = sm8750p,
            model = model,
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.SNAPDRAGON,
            engineCapabilities = caps,
        )
        assertEquals("/models/mmproj-BF16.gguf", defaultCfg.mmprojPath)
        assertTrue(defaultCfg.cliArgs.contains("--ctx-checkpoints") && defaultCfg.cliArgs.contains("2"))

        // Tenacity retry stage 1 sets skipMmprojForMemory = true.
        val retryCfg = AutoAcceleratorSelector.resolve(
            hardware = sm8750p,
            model = model,
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.SNAPDRAGON,
            engineCapabilities = caps,
            skipMmprojForMemory = true,
        )
        assertNull(retryCfg.mmprojPath)
        assertTrue(retryCfg.reasonSummary.contains("mmproj省略"))

        val visionCfg = AutoAcceleratorSelector.resolve(
            hardware = sm8750p,
            model = model,
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.SNAPDRAGON,
            engineCapabilities = caps,
            forceIncludeMmproj = true,
        )
        assertEquals("/models/mmproj-BF16.gguf", visionCfg.mmprojPath)
    }
}
