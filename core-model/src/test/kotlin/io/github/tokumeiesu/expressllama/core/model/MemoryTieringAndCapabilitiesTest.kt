package io.github.tokumeiesu.expressllama.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MemoryTieringAndCapabilitiesTest {
    private val sm8750p = HardwareProfile(
        socManufacturer = "QUALCOMM",
        socModel = "SM8750P",
        gpuVendor = GpuVendor.QUALCOMM_ADRENO,
        gpuName = "Adreno (TM) 830",
        htpArch = "v79",
        totalRamBytes = 15_890_000_000L, // ~14.80 GiB reported on real device
        availableRamBytes = 10_000_000_000L,
        cpuCores = 8,
        supportsOpenCl = true,
        supportsVulkan = true,
        hexagonProbeOk = true,
        openClProbeOk = true,
        vulkanProbeOk = false,
    )

    @Test
    fun qwen4PleMoeModel_usesLazyUfsAndFitAutoInsteadOfForcedNgl99() {
        val model = ModelAsset(
            id = "qwen4-ple",
            displayName = "Qwen4-35B-A3B-Uncensored-AD-IQ2_XXS",
            repoId = "AtomicChat/Qwen4-35B-A3B-Uncensored-GGUF",
            primaryFilePath = "/models/Qwen4-35B-A3B-Uncensored-AD-IQ2_XXS-00001-of-00002.gguf",
            shardPaths = listOf("/models/s1.gguf", "/models/s2.gguf"),
            expectedShardCount = 2,
            totalSizeBytes = 23_139_428_832L,
            lazyDiskBytes = 11_520_258_240L,
            quantLabel = "IQ2_XXS",
            quantKind = GgufQuantKind.I_QUANT,
            architecture = "qwen4exp",
            isMoe = true,
            expertCount = 256,
            hasEmbeddedMtp = true,
            hasPerLayerEmbeddingsOrEngram = true,
        )
        val caps = EngineCapabilities.parseHelpOutput(
            "--load-mode --lazy-mode --fit --fit-target --fit-ctx --moe-cache-fit --moe-cache-mib --n-cpu-moe --no-host --spec-type --lora",
            engineBuild = 13733,
        )
        val cfg = AutoAcceleratorSelector.resolve(
            hardware = sm8750p,
            model = model,
            engineNativeLibDir = "/data/app/engine/lib/arm64",
            installedVariant = EngineVariant.SNAPDRAGON,
            engineCapabilities = caps,
            openClCacheDir = "/data/user/0/app/cache/opencl-cache",
        )
        assertEquals(BackendType.OPENCL_ADRENO, cfg.backend)
        assertEquals(LoadMode.MMAP, cfg.loadMode)
        assertEquals(LazyMode.ON, cfg.lazyMode)
        assertTrue(cfg.fitAuto)
        assertEquals(-1, cfg.nGpuLayers)
        assertTrue(cfg.cliArgs.contains("--fit"))
        assertTrue(cfg.cliArgs.contains("--fit-target"))
        assertTrue(cfg.cliArgs.contains("--fit-ctx"))
        assertFalse(cfg.cliArgs.contains("-ngl"))
        assertEquals("1", cfg.env["GGML_OPENCL_ADRENO_USE_LARGE_BUFFER"])
        assertEquals("/data/user/0/app/cache/opencl-cache", cfg.env["GGML_OPENCL_KERNEL_CACHE_DIR"])
        assertTrue(cfg.reasonSummary.contains("UFS遅延読込"))
        assertTrue(cfg.reasonSummary.contains("RAM+GPU自動配置"))
    }

    @Test
    fun embeddedMtp_staysEnabledWhenOnlyLazyPleShardPushesTotalAboveRam() {
        val model = ModelAsset(
            id = "ple-mtp",
            displayName = "PLE Medium Model",
            repoId = "org/ple-model",
            primaryFilePath = "/models/s1.gguf",
            totalSizeBytes = 16L * 1024 * 1024 * 1024,
            lazyDiskBytes = 10L * 1024 * 1024 * 1024, // resident is only 6 GiB!
            quantLabel = "Q4_K_M",
            quantKind = GgufQuantKind.K_QUANT,
            hasEmbeddedMtp = true,
            hasPerLayerEmbeddingsOrEngram = true,
        )
        val cfg = AutoAcceleratorSelector.resolve(
            hardware = sm8750p,
            model = model,
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.SNAPDRAGON,
            engineCapabilities = EngineCapabilities.parseHelpOutput("--spec-type --load-mode --lazy-mode --fit"),
        )
        assertEquals(SpeculativeMode.DRAFT_MTP, cfg.speculative)
        assertTrue(cfg.cliArgs.contains("--spec-type"))
        assertTrue(cfg.cliArgs.contains("draft-mtp"))
    }

    @Test
    fun multiSessionHexagon_setsMatchingDevicesAndLibhtpDirEnv() {
        val model = ModelAsset(
            id = "hex-big",
            displayName = "Big Q4_0",
            repoId = "org/big",
            primaryFilePath = "/models/big-Q4_0.gguf",
            totalSizeBytes = 5L * 1024 * 1024 * 1024,
            quantLabel = "Q4_0",
            quantKind = GgufQuantKind.Q4_0,
        )
        val cfg = AutoAcceleratorSelector.resolve(
            hardware = sm8750p,
            model = model,
            engineNativeLibDir = "/data/app/engine/lib/arm64",
            installedVariant = EngineVariant.SNAPDRAGON,
            forceNoHost = true,
            engineCapabilities = EngineCapabilities.parseHelpOutput("--load-mode --no-host --fit"),
        )
        assertEquals(BackendType.HEXAGON_HTP, cfg.backend)
        assertEquals("HTP0:0,HTP0:1", cfg.deviceArg)
        assertEquals("HTP0:0,HTP0:1", cfg.env["GGML_HEXAGON_DEVICES"])
        assertEquals("/data/app/engine/lib/arm64", cfg.env["GGML_HEXAGON_LIBHTP_DIR"])
        assertEquals("/data/app/engine/lib/arm64", cfg.env["ADSP_LIBRARY_PATH"])
        assertFalse(cfg.env["LD_LIBRARY_PATH"]!!.contains("/vendor/lib64"))
        assertTrue(cfg.cliArgs.contains("--no-host"))
    }

    @Test
    fun extraLibDirs_appendedForOpenClAndSkippedForCleanHexagon() {
        val hw = sm8750p.copy(
            extraLibDirs = listOf("/vendor/lib64"),
            hexagonRequiresCleanEnv = true,
        )
        val openClModel = ModelAsset(
            id = "ocl1",
            displayName = "UD Model",
            repoId = "org/ud",
            primaryFilePath = "/models/ud.gguf",
            totalSizeBytes = 4L * 1024 * 1024 * 1024,
            quantLabel = "UD-Q4_K_XL",
            quantKind = GgufQuantKind.UD_MIXED,
        )
        val oclCfg = AutoAcceleratorSelector.resolve(
            hardware = hw,
            model = openClModel,
            engineNativeLibDir = "/data/app/engine/lib/arm64",
            installedVariant = EngineVariant.SNAPDRAGON,
        )
        assertEquals(BackendType.OPENCL_ADRENO, oclCfg.backend)
        assertEquals("/data/app/engine/lib/arm64:/vendor/lib64", oclCfg.env["LD_LIBRARY_PATH"])

        val htpModel = ModelAsset(
            id = "htp1",
            displayName = "Q4_0 Model",
            repoId = "org/q4",
            primaryFilePath = "/models/q4.gguf",
            totalSizeBytes = 2L * 1024 * 1024 * 1024,
            quantLabel = "Q4_0",
            quantKind = GgufQuantKind.Q4_0,
        )
        val htpCfg = AutoAcceleratorSelector.resolve(
            hardware = hw,
            model = htpModel,
            engineNativeLibDir = "/data/app/engine/lib/arm64",
            installedVariant = EngineVariant.SNAPDRAGON,
        )
        assertEquals(BackendType.HEXAGON_HTP, htpCfg.backend)
        assertEquals("/data/app/engine/lib/arm64", htpCfg.env["LD_LIBRARY_PATH"])
    }

    @Test
    fun hexagonExtraLibDirsAndExtraEnv_areScopedCorrectly() {
        val hw = sm8750p.copy(
            extraLibDirs = listOf("/system/lib64", "/vendor/lib64"),
            hexagonExtraLibDirs = listOf("/data/user/0/app/no_backup/linker-shim"),
            extraEnv = mapOf("LD_PRELOAD" to "/system/lib64/libc++.so"),
            hexagonRequiresCleanEnv = false,
        )
        val openClModel = ModelAsset(
            id = "ocl2",
            displayName = "UD Model",
            repoId = "org/ud",
            primaryFilePath = "/models/ud.gguf",
            totalSizeBytes = 4L * 1024 * 1024 * 1024,
            quantLabel = "UD-Q4_K_XL",
            quantKind = GgufQuantKind.UD_MIXED,
        )
        val oclCfg = AutoAcceleratorSelector.resolve(
            hardware = hw,
            model = openClModel,
            engineNativeLibDir = "/data/app/engine/lib/arm64",
            installedVariant = EngineVariant.SNAPDRAGON,
        )
        assertEquals(BackendType.OPENCL_ADRENO, oclCfg.backend)
        assertEquals("/data/app/engine/lib/arm64:/system/lib64:/vendor/lib64", oclCfg.env["LD_LIBRARY_PATH"])
        assertEquals("/system/lib64/libc++.so", oclCfg.env["LD_PRELOAD"])

        val htpModel = ModelAsset(
            id = "htp2",
            displayName = "Q4_0 Model",
            repoId = "org/q4",
            primaryFilePath = "/models/q4.gguf",
            totalSizeBytes = 2L * 1024 * 1024 * 1024,
            quantLabel = "Q4_0",
            quantKind = GgufQuantKind.Q4_0,
        )
        val htpCfg = AutoAcceleratorSelector.resolve(
            hardware = hw,
            model = htpModel,
            engineNativeLibDir = "/data/app/engine/lib/arm64",
            installedVariant = EngineVariant.SNAPDRAGON,
        )
        assertEquals(BackendType.HEXAGON_HTP, htpCfg.backend)
        assertEquals("/data/app/engine/lib/arm64:/data/user/0/app/no_backup/linker-shim", htpCfg.env["LD_LIBRARY_PATH"])
        assertFalse(htpCfg.env.containsKey("LD_PRELOAD"))
    }

    @Test
    fun ggufHeaderReader_parsesExpertCountForMoeModels() {
        val buf = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x46554747)
        buf.putInt(3)
        buf.putLong(10L)
        buf.putLong(2L)
        fun putStr(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            buf.putLong(b.size.toLong())
            buf.put(b)
        }
        putStr("general.architecture"); buf.putInt(8); putStr("qwen4exp")
        putStr("qwen4exp.expert_count"); buf.putInt(4); buf.putInt(256)
        val meta = GgufHeaderReader.parseBytes(buf.array().copyOf(buf.position()))!!
        assertEquals(256, meta.expertCount)
        assertTrue(meta.isMoe)
    }
}
