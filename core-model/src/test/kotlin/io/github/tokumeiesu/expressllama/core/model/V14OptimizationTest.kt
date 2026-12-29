package io.github.tokumeiesu.expressllama.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class V14OptimizationTest {
    private val gib = 1024L * 1024L * 1024L

    @Test
    fun usableRamBudgetUsesAdaptiveHeadroomOn15GbTablet() {
        val hw = HardwareProfile(
            socManufacturer = "Qualcomm",
            socModel = "SM8750P",
            gpuVendor = GpuVendor.QUALCOMM_ADRENO,
            gpuName = "Adreno (TM) 830",
            totalRamBytes = (14.8 * gib).toLong(),
            cpuCores = 8,
            openClProbeOk = true,
            supportsOpenCl = true,
        )
        // Tighter OS reserve (3.2 GiB on >=14 GiB) prevents LMK/OOM kills on TB322FC while keeping >11 GiB.
        assertTrue(hw.usableLlmRamBytes > 11L * gib)
        assertTrue(hw.usableLlmRamBytes < 12.5 * gib)
    }

    @Test
    fun openClFitTargetUsesTighterReserveAndPMinPruningOnLazyMoe() {
        val hw = HardwareProfile(
            socManufacturer = "Qualcomm",
            socModel = "SM8750P",
            gpuVendor = GpuVendor.QUALCOMM_ADRENO,
            gpuName = "Adreno (TM) 830",
            totalRamBytes = (14.8 * gib).toLong(),
            cpuCores = 8,
            openClProbeOk = true,
            supportsOpenCl = true,
        )
        val model = ModelAsset(
            id = "qwen4-moe",
            displayName = "Qwen4-35B-A3B-IQ2_XXS",
            repoId = "AtomicChat/Qwen4",
            primaryFilePath = "/tmp/qwen4.gguf",
            totalSizeBytes = 17L * gib,
            lazyDiskBytes = 10L * gib,
            quantLabel = "IQ2_XXS",
            quantKind = GgufQuantKind.I_QUANT,
            isMoe = true,
            expertCount = 256,
            sidecars = listOf(
                SidecarAsset(SidecarKind.DRAFT_DFLASH2, "/tmp/dflash2.gguf", "dflash2.gguf", 300L * 1024 * 1024),
            ),
        )
        val caps = EngineCapabilities(
            supportedFlags = setOf("--fit", "--fit-target", "--spec-type", "--spec-draft-p-min", "--direct-io"),
            speculativeTypes = listOf("draft-dflash2"),
            probedAtBuild = 13733,
        )
        val cfg = AutoAcceleratorSelector.resolve(
            hardware = hw,
            model = model,
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.SNAPDRAGON,
            engineCapabilities = caps,
        )
        val fitIdx = cfg.cliArgs.indexOf("--fit-target")
        assertTrue(fitIdx >= 0)
        val targetMiB = cfg.cliArgs[fitIdx + 1].toInt()
        assertTrue("Expected safe OOM-preventing fit-target 2048..3072 MiB, got $targetMiB", targetMiB in 2048..3072)
        assertEquals(0.25f, cfg.draftPMin)
        assertTrue("--direct-io" in cfg.cliArgs)
        assertEquals("4", cfg.env["LLAMA_MOE_IO_THREADS"])
        assertEquals("1", cfg.env["LLAMA_MOE_AUTO_WINDOW"])
        assertEquals("1", cfg.env["LLAMA_MOE_DYNAMIC_WINDOW"])
        assertEquals("1", cfg.env["LLAMA_MOE_CHUNK_PAGING"])
    }

    @Test
    fun vulkanLongContextAutoEnablesQ8KvCache() {
        val hw = HardwareProfile(
            socManufacturer = "ARM",
            socModel = "MT6991",
            gpuVendor = GpuVendor.ARM_MALI,
            gpuName = "Immortalis-G925",
            totalRamBytes = 16L * gib,
            cpuCores = 8,
            vulkanProbeOk = true,
            supportsVulkan = true,
        )
        val model = ModelAsset(
            id = "dense-4b",
            displayName = "Qwen3-4B",
            repoId = "Qwen/Qwen3-4B-GGUF",
            primaryFilePath = "/tmp/q.gguf",
            totalSizeBytes = 3L * gib,
            quantLabel = "Q4_K_M",
            quantKind = GgufQuantKind.K_QUANT,
        )
        val cfg = AutoAcceleratorSelector.resolve(
            hardware = hw,
            model = model,
            overrides = ModelLaunchOverrides(contextSize = 32768),
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.VULKAN,
        )
        assertEquals("q8_0", cfg.kvCacheTypeK)
        assertEquals("q8_0", cfg.kvCacheTypeV)
    }
}
