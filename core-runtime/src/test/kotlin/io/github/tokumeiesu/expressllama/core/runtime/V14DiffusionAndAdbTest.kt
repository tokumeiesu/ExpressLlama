package io.github.tokumeiesu.expressllama.core.runtime

import io.github.tokumeiesu.expressllama.core.model.HardwareProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V14DiffusionAndAdbTest {
    @Test
    fun sdParameterSelectorAppliesOverridesAndSafeFallback() {
        val hw = HardwareProfile(totalRamBytes = 15L * 1024 * 1024 * 1024, cpuCores = 8)
        val model = SdModelBundle(
            name = "flux-schnell",
            primaryPath = "/models/sd/flux.safetensors",
            isStandaloneDiffusion = true,
            sizeBytes = 4L * 1024 * 1024 * 1024,
        )
        val overrides = SdModelOverrides(
            width = 640,
            height = 640,
            steps = 6,
            cfgScale = 1.5f,
            sampler = "euler",
            vaePath = "/models/sd/ae.safetensors",
        )
        val merged = SdParameterSelector.applyOverrides(SdGenerationParams(prompt = "cat"), overrides)
        val resolved = SdParameterSelector.resolve(merged, model, hw)
        assertEquals(640, resolved.width)
        assertEquals(6, resolved.steps)
        assertEquals(1.5f, resolved.cfgScale)

        val caps = DiffusionCapabilities(
            isProbed = true,
            supportedFlags = setOf("--diffusion-fa", "--sampling-method", "--vae-tiling", "--mmap", "--offload-to-cpu"),
            supportsDiffusionFa = true,
            supportsVaeTiling = true,
            supportsMmap = true,
            supportsOffloadToCpu = true,
        )
        val normalArgs = SdParameterSelector.buildCliArgs(model, resolved, "/out.png", 6, lowRam = false, capabilities = caps, overrides = overrides, safeFallback = false)
        assertTrue("--diffusion-fa" in normalArgs)
        assertTrue("--sampling-method" in normalArgs)
        assertTrue("--vae" in normalArgs)

        val fallbackArgs = SdParameterSelector.buildCliArgs(model, resolved, "/out.png", 6, lowRam = true, capabilities = caps, overrides = overrides, safeFallback = true)
        assertFalse("--diffusion-fa" in fallbackArgs)
        assertFalse("--sampling-method" in fallbackArgs)
        assertTrue("--vae-tiling" in fallbackArgs)
        assertTrue("--offload-to-cpu" in fallbackArgs)
        assertTrue("--mmap" in fallbackArgs)
    }

    @Test
    fun sdPrefersAttnTypeAndAddsCpuBackendOnSafeFallback() {
        val hw = HardwareProfile(totalRamBytes = 15L * 1024 * 1024 * 1024, cpuCores = 8)
        val model = SdModelBundle(
            name = "qwen-image-2.1-step90000-Q4_0",
            primaryPath = "/sd/qwen-image-2.1-step90000-Q4_0.gguf",
            isStandaloneDiffusion = true,
            vaePath = "/sd/qwen_image_2.1_vae_bf16.safetensors",
            llmPath = "/sd/Qwen3-VL-8B-Instruct-Q4_K_M.gguf",
            sizeBytes = 4L * 1024 * 1024 * 1024,
        )
        val caps = DiffusionCapabilities.parseHelpOutput(
            helpText = "--attn-type MODE --diffusion-fa --backend NAME --vae-tiling --mmap --offload-to-cpu",
            backends = setOf("vulkan", "cpu"),
            hardwareVulkanOk = true,
        )
        assertTrue(caps.supportsAttnType)
        val resolved = SdParameterSelector.resolve(SdGenerationParams(prompt = "kitten"), model, hw)
        val normalArgs = SdParameterSelector.buildCliArgs(model, resolved, "/out.png", 6, lowRam = true, capabilities = caps, safeFallback = false)
        assertTrue("--attn-type" in normalArgs)
        assertTrue("off,diffusion=flash" in normalArgs)
        assertFalse("--diffusion-fa" in normalArgs)
        assertTrue("--backend" in normalArgs)
        assertTrue("vulkan" in normalArgs)
        assertTrue("--llm" in normalArgs)
        assertTrue("--vae" in normalArgs)

        assertEquals("297/297 - 12.34MB/s", SdParameterSelector.stripAnsi("\r297/297 - 12.34MB/s\u001B[K"))
        assertTrue(SdParameterSelector.stripAnsi("297/297 - 0.00MB/s[K").endsWith("0.00MB/s"))
        assertTrue(SdParameterSelector.isNonRetryableOnCpu("[E] LLM prompt encoding failed --- llm_conditioner.cpp:542"))
        assertFalse(SdParameterSelector.isNonRetryableOnCpu("vk_error_out_of_device_memory"))

        val fallbackArgs = SdParameterSelector.buildCliArgs(model, resolved, "/out.png", 6, lowRam = true, capabilities = caps, safeFallback = true)
        assertFalse("--attn-type" in fallbackArgs)
        assertFalse("--diffusion-fa" in fallbackArgs)
        assertTrue("--backend" in fallbackArgs)
        assertTrue("cpu" in fallbackArgs)
    }

    @Test
    fun sdPreflightCatchesMissingEncoderAndErrorSummaryPreservesReason() {
        val bare = SdModelBundle(
            name = "qwen-image-2.1-step90000-Q4_0",
            primaryPath = "/sd/qwen-image-2.1-step90000-Q4_0.gguf",
            isStandaloneDiffusion = true,
        )
        val err = SdParameterSelector.validateStandalonePrerequisites(bare)
        assertTrue(err != null && err.contains("Qwen3-VL-8B-Instruct-GGUF") && err.contains("qwen_image_2.1_vae_bf16"))
        assertNull(SdParameterSelector.validateStandalonePrerequisites(bare, SdModelOverrides(llmPath = "/sd/qwen3vl.gguf")))

        val summary = SdParameterSelector.buildErrorSummary(
            exitCode = 1,
            args = listOf("--diffusion-model", "/sd/qwen-image-2.1.gguf"),
            logLines = listOf(
                "error: a checkpoint or text encoder path is required",
                "ggml_vulkan: Found 1 Vulkan devices:",
                "ggml_vulkan: 0 = Adreno (TM) 830",
            ) + (1..20).map { "verbose info line $it" },
        )
        assertTrue(summary.contains("a checkpoint or text encoder path is required"))
    }

    @Test
    fun sdScannerFindsCompanionsInSubdirsAndSharedRootWithoutListingEncoders() {
        val root = java.nio.file.Files.createTempDirectory("sd-scan-test").toFile()
        try {
            val modelDir = java.io.File(root, "chatrlabs__Qwen-Image-2.1").apply { mkdirs() }
            val vaeDir = java.io.File(root, "vae").apply { mkdirs() }
            val encDir = java.io.File(root, "text_encoders").apply { mkdirs() }
            val big = ByteArray(1024)
            val dit = java.io.File(modelDir, "qwen-image-2.1-step90000-Q4_0.gguf")
            val vae = java.io.File(vaeDir, "qwen_image_2.1_vae_bf16.safetensors")
            val llm = java.io.File(encDir, "Qwen3-VL-8B-Instruct-Q4_K_M.gguf")
            java.io.RandomAccessFile(dit, "rw").use { it.setLength(160L * 1024 * 1024); it.write(big) }
            java.io.RandomAccessFile(vae, "rw").use { it.setLength(160L * 1024 * 1024); it.write(big) }
            java.io.RandomAccessFile(llm, "rw").use { it.setLength(160L * 1024 * 1024); it.write(big) }

            val found = SdModelScanner.scan(listOf(root.absolutePath))
            assertEquals(1, found.size)
            assertEquals(dit.absolutePath, found[0].primaryPath)
            assertEquals(vae.absolutePath, found[0].vaePath)
            assertEquals(llm.absolutePath, found[0].llmPath)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sdAutoAttachFindsDownloadedEncoderAndVaeFromSharedInventory() {
        val root = java.nio.file.Files.createTempDirectory("sd-inv-test").toFile()
        val otherDir = java.nio.file.Files.createTempDirectory("sd-llm-dir").toFile()
        try {
            val enc = java.io.File(otherDir, "Qwen3-VL-8B-Instruct-Q4_K_M.gguf")
            val vae = java.io.File(root, "qwen_image_2.1_vae_bf16.safetensors")
            java.io.RandomAccessFile(enc, "rw").use { it.setLength(20L * 1024 * 1024) }
            java.io.RandomAccessFile(vae, "rw").use { it.setLength(20L * 1024 * 1024) }

            val inventory = SdModelScanner.listCompanionAssets(listOf(root.absolutePath, otherDir.absolutePath))
            assertTrue(enc.absolutePath in inventory.textEncoders)
            assertTrue(vae.absolutePath in inventory.vaes)

            val bare = SdModelBundle(
                name = "qwen-image-2.1-step90000-Q4_0",
                primaryPath = java.io.File(root, "qwen-image-2.1-step90000-Q4_0.gguf").absolutePath,
                isStandaloneDiffusion = true,
            )
            val attached = SdParameterSelector.autoAttachDownloadedCompanions(bare, SdModelOverrides(), inventory)
            assertEquals(enc.absolutePath, attached.llmPath)
            assertEquals(vae.absolutePath, attached.vaePath)
            assertNull(SdParameterSelector.validateStandalonePrerequisites(attached, SdModelOverrides()))
        } finally {
            root.deleteRecursively()
            otherDir.deleteRecursively()
        }
    }

    @Test
    fun sdOpenClFlagsTaesdAutoFitAndEcma48StripWork() {
        val hw = HardwareProfile(totalRamBytes = 15L * 1024 * 1024 * 1024, cpuCores = 8)
        val model = SdModelBundle(
            name = "flux-schnell-Q4_0",
            primaryPath = "/sd/flux-schnell-Q4_0.gguf",
            isStandaloneDiffusion = true,
            taesdPath = "/sd/taef1.safetensors",
            t5xxlPath = "/sd/t5xxl_fp8.safetensors",
            sizeBytes = 6L * 1024 * 1024 * 1024,
        )
        val caps = DiffusionCapabilities.parseHelpOutput(
            helpText = "--taesd PATH --auto-fit MODE --attn-type MODE --diffusion-conv-direct --vae-conv-direct --backend NAME --vae-tiling --mmap --offload-to-cpu -v",
            backends = setOf("opencl", "vulkan", "cpu"),
            hardwareVulkanOk = true,
            hardwareOpenClOk = true,
        )
        assertTrue(caps.supportsOpenClBackend)
        assertTrue(caps.supportsTaesd)
        assertTrue(caps.supportsAutoFit)
        val resolved = SdParameterSelector.resolve(SdGenerationParams(prompt = "fox"), model, hw)
        val openClArgs = SdParameterSelector.buildCliArgs(
            model = model,
            params = resolved,
            outputPath = "/out.png",
            threads = 6,
            lowRam = true,
            capabilities = caps,
            safeFallback = false,
            useOpenClBinary = true,
        )
        assertTrue("--taesd" in openClArgs)
        assertFalse("--vae" in openClArgs)
        assertFalse("--vae-tiling" in openClArgs)
        assertFalse("--mmap" in openClArgs)
        assertFalse("--offload-to-cpu" in openClArgs)
        assertFalse("--attn-type" in openClArgs)
        // Non-Nitro models must keep sd.cpp's built-in --auto-fit ON (SDActivity.java:473).
        assertFalse("--auto-fit" in openClArgs)
        assertTrue("--diffusion-conv-direct" in openClArgs)
        assertTrue("--vae-conv-direct" in openClArgs)
        assertTrue("-v" in openClArgs)
        assertFalse("--backend" in openClArgs)

        val nitroModel = model.copy(name = "NitroSD-Realism-Q4_0")
        val capsWithShift = DiffusionCapabilities.parseHelpOutput(
            helpText = "--taesd PATH --auto-fit MODE --timestep-shift N --scheduler NAME -v",
            backends = setOf("opencl", "vulkan", "cpu"),
            hardwareVulkanOk = true,
            hardwareOpenClOk = true,
        )
        val nitroResolved = SdParameterSelector.resolve(SdGenerationParams(prompt = "fox"), nitroModel, hw)
        assertEquals(1, nitroResolved.steps)
        assertEquals(1.0f, nitroResolved.cfgScale)
        assertEquals("sgm_uniform", nitroResolved.scheduler)
        val nitroArgs = SdParameterSelector.buildCliArgs(
            model = nitroModel,
            params = nitroResolved,
            outputPath = "/out.png",
            threads = 4,
            lowRam = true,
            capabilities = capsWithShift,
            safeFallback = false,
            useOpenClBinary = true,
        )
        assertTrue("--timestep-shift" in nitroArgs && "250" in nitroArgs)
        assertTrue("--auto-fit" in nitroArgs && "off" in nitroArgs)
        assertTrue("--scheduler" in nitroArgs && "sgm_uniform" in nitroArgs)
        assertFalse(SdParameterSelector.isNonRetryableOnCpu("exit=137"))
        assertFalse(SdParameterSelector.isNonRetryableOnCpu("exit=134"))
        assertEquals("step 4/4", SdParameterSelector.stripAnsi("\u001B[2K\u001B[32mstep 4/4\u001B[0m\r"))

        val capsWithOnCpu = DiffusionCapabilities.parseHelpOutput(
            helpText = "--taesd PATH --auto-fit MODE --clip-on-cpu --vae-on-cpu --vae-tiling --mmap --offload-to-cpu -v",
            backends = setOf("opencl", "vulkan", "cpu"),
            hardwareVulkanOk = true,
            hardwareOpenClOk = true,
        )
        val saverArgs = SdParameterSelector.buildCliArgs(
            model = model.copy(taesdPath = null, vaePath = "/sd/ae.safetensors"),
            params = resolved,
            outputPath = "/out.png",
            threads = 4,
            lowRam = true,
            capabilities = capsWithOnCpu,
            safeFallback = false,
            useOpenClBinary = true,
            memorySaver = true,
        )
        assertTrue("--offload-to-cpu" in saverArgs)
        assertTrue("--mmap" in saverArgs)
        assertTrue("--vae-tiling" in saverArgs)
        assertTrue("--clip-on-cpu" in saverArgs)
        assertTrue("--vae-on-cpu" in saverArgs)
    }

    @Test
    fun androidControlParsesHostPortSafely() {
        assertEquals("127.0.0.1" to 37521, AndroidControlBridge.parseHostPort("127.0.0.1:37521"))
        assertNull(AndroidControlBridge.parseHostPort("127.0.0.1"))
        assertNull(AndroidControlBridge.parseHostPort("127.0.0.1:99999"))
        assertNull(AndroidControlBridge.parseHostPort(""))
    }
}
