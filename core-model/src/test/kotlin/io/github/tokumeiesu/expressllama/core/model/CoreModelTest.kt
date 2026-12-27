package io.github.tokumeiesu.expressllama.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CoreModelTest {
    private val snapdragon8Elite16Gb = HardwareProfile(
        socManufacturer = "Qualcomm",
        socModel = "SM8750",
        hardwareName = "sun",
        gpuVendor = GpuVendor.QUALCOMM_ADRENO,
        gpuName = "Adreno (TM) 830",
        htpArch = "v79",
        totalRamBytes = 16L * 1024 * 1024 * 1024,
        availableRamBytes = 12L * 1024 * 1024 * 1024,
        cpuCores = 8,
        supportsOpenCl = true,
        supportsVulkan = true,
        hexagonProbeOk = true,
        openClProbeOk = true,
        vulkanProbeOk = false,
    )

    private val maliDevice = HardwareProfile(
        socManufacturer = "MediaTek",
        socModel = "MT6991",
        gpuVendor = GpuVendor.ARM_MALI,
        gpuName = "Immortalis-G925",
        totalRamBytes = 12L * 1024 * 1024 * 1024,
        availableRamBytes = 9L * 1024 * 1024 * 1024,
        cpuCores = 8,
        supportsOpenCl = false,
        supportsVulkan = true,
        hexagonProbeOk = false,
        openClProbeOk = false,
        vulkanProbeOk = true,
        vulkanCoopmatDisabled = true,
    )

    @Test
    fun snapdragon8Elite_selectsHexagonMultiSession_forLargeQ4_0WithDFlash2() {
        val model = ModelAsset(
            id = "m1",
            displayName = "Model 7B Q4_0",
            repoId = "org/model",
            primaryFilePath = "/storage/emulated/0/Download/ExpressLlama/models/org__model/model-Q4_0.gguf",
            totalSizeBytes = 5L * 1024 * 1024 * 1024,
            quantLabel = "Q4_0",
            quantKind = GgufQuantKind.Q4_0,
            hasEmbeddedMtp = true,
            sidecars = listOf(
                SidecarAsset(SidecarKind.DRAFT_DFLASH, "/p/dflash.gguf", "dflash.gguf", 400_000_000L),
                SidecarAsset(SidecarKind.DRAFT_DFLASH2, "/p/dflash2.gguf", "dflash2.gguf", 420_000_000L),
                SidecarAsset(SidecarKind.MMPROJ, "/p/mmproj.gguf", "mmproj.gguf", 300_000_000L),
            ),
        )
        val resolved = AutoAcceleratorSelector.resolve(
            hardware = snapdragon8Elite16Gb,
            model = model,
            engineNativeLibDir = "/data/app/engine/lib/arm64",
            installedVariant = EngineVariant.SNAPDRAGON,
        )
        assertEquals(BackendType.HEXAGON_HTP, resolved.backend)
        assertEquals("HTP0:0,HTP0:1", resolved.deviceArg)
        assertEquals(LoadMode.NONE, resolved.loadMode)
        assertEquals(SpeculativeMode.DRAFT_DFLASH2, resolved.speculative)
        assertEquals("/p/dflash2.gguf", resolved.draftModelPath)
        assertEquals("/p/mmproj.gguf", resolved.mmprojPath)
        assertEquals("/data/app/engine/lib/arm64", resolved.env["ADSP_LIBRARY_PATH"])
        assertEquals("/data/app/engine/lib/arm64", resolved.env["LD_LIBRARY_PATH"])
        assertFalse(resolved.env["LD_LIBRARY_PATH"]!!.contains("/vendor/lib64"))
        assertTrue(resolved.cliArgs.contains("draft-dflash2"))
    }

    @Test
    fun snapdragon8Elite_selectsOpenCl_withoutForcedKvCache_forUnslothDynamic() {
        val model = ModelAsset(
            id = "ud1",
            displayName = "Qwen3.5 9B UD-Q4_K_XL",
            repoId = "unsloth/Qwen3.5-9B-GGUF",
            primaryFilePath = "/storage/emulated/0/Download/ExpressLlama/models/unsloth__Qwen3.5-9B-GGUF/Qwen3.5-9B-UD-Q4_K_XL.gguf",
            totalSizeBytes = 6L * 1024 * 1024 * 1024,
            quantLabel = "UD-Q4_K_XL",
            quantKind = GgufQuantKind.UD_MIXED,
            hasEmbeddedMtp = true,
        )
        val resolved = AutoAcceleratorSelector.resolve(
            hardware = snapdragon8Elite16Gb,
            model = model,
            engineNativeLibDir = "/data/app/engine/lib/arm64",
            installedVariant = EngineVariant.SNAPDRAGON,
        )
        assertEquals(BackendType.OPENCL_ADRENO, resolved.backend)
        assertEquals("GPUOpenCL", resolved.deviceArg)
        assertNull(resolved.kvCacheTypeK)
        assertNull(resolved.kvCacheTypeV)
        assertEquals(LoadMode.MMAP, resolved.loadMode)
        assertEquals(LazyMode.AUTO, resolved.lazyMode)
        assertEquals(SpeculativeMode.DRAFT_MTP, resolved.speculative)
        assertNull(resolved.draftModelPath)
    }

    @Test
    fun maliDevice_selectsVulkanAndAppliesCoopmatWorkaround() {
        val model = ModelAsset(
            id = "mali1",
            displayName = "Gemma 4 E4B Q4_K_M",
            repoId = "org/gemma-4",
            primaryFilePath = "/storage/emulated/0/Download/ExpressLlama/models/org__gemma-4/gemma-4-Q4_K_M.gguf",
            totalSizeBytes = 3L * 1024 * 1024 * 1024,
            quantLabel = "Q4_K_M",
            quantKind = GgufQuantKind.K_QUANT,
        )
        val resolved = AutoAcceleratorSelector.resolve(
            hardware = maliDevice,
            model = model,
            engineNativeLibDir = "/data/app/vulkan/lib/arm64",
            installedVariant = EngineVariant.VULKAN,
        )
        assertEquals(BackendType.VULKAN, resolved.backend)
        assertEquals("Vulkan0", resolved.deviceArg)
        assertEquals("1", resolved.env["GGML_VK_DISABLE_COOPMAT"])
        assertEquals("Vulkan Mali", resolved.badgeLabel)
    }

    @Test
    fun ggufHeaderReader_parsesEmbeddedMtpAndTruncatedRangeSafely() {
        val bytes = buildFakeGguf(
            strings = mapOf("general.architecture" to "qwen3", "general.name" to "Qwen3.5-9B"),
            uints = mapOf("qwen3.nextn_predict_layers" to 1, "qwen3.block_count" to 32),
            includeTruncatedTrailingString = true,
        )
        val meta = GgufHeaderReader.parseBytes(bytes)!!
        assertEquals(3, meta.version)
        assertEquals("qwen3", meta.architecture)
        assertTrue(meta.hasEmbeddedMtp)
        assertEquals(32, meta.blockCount)
        assertTrue(meta.truncated)
    }

    @Test
    fun storagePaths_parsesShardsAndSidecarsAndUdQuant() {
        val shard = StoragePaths.parseShard("Qwen3.8-UD-Q4_K_XL-00001-of-00003.gguf")!!
        assertEquals(1, shard.index)
        assertEquals(3, shard.total)
        assertEquals("UD-Q4_K_XL", StoragePaths.detectQuantLabel("Qwen3.8-UD-Q4_K_XL.gguf"))
        assertEquals(GgufQuantKind.UD_MIXED, StoragePaths.classifyQuantKind("UD-Q4_K_XL"))
        assertEquals(SidecarKind.DRAFT_DFLASH2, StoragePaths.classifySidecarFileName("Qwen-DFlash2-Q4_K_M.gguf"))
        assertEquals(SidecarKind.MMPROJ, StoragePaths.classifySidecarFileName("mmproj-Q8_0.gguf"))
        assertEquals(SidecarKind.MTP_HEAD, StoragePaths.classifySidecarFileName("mtp-Qwen3.6-27B-Q8_0.gguf"))
    }

    private fun buildFakeGguf(
        strings: Map<String, String>,
        uints: Map<String, Int>,
        includeTruncatedTrailingString: Boolean,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeInt(v: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun writeLong(v: Long) = out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        fun writeStr(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            writeLong(b.size.toLong())
            out.write(b)
        }
        writeInt(0x46554747) // GGUF
        writeInt(3)
        writeLong(10L)
        writeLong((strings.size + uints.size + if (includeTruncatedTrailingString) 1 else 0).toLong())
        for ((k, v) in strings) {
            writeStr(k); writeInt(8); writeStr(v)
        }
        for ((k, v) in uints) {
            writeStr(k); writeInt(4); writeInt(v)
        }
        if (includeTruncatedTrailingString) {
            writeStr("tokenizer.ggml.tokens")
            writeInt(9) // array
            writeInt(8) // string
            writeLong(10000L) // truncated before array bytes
        }
        return out.toByteArray()
    }
}
