package io.github.tokumeiesu.expressllama.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReasoningAndFallbackTest {
    private val snapdragon8Elite = HardwareProfile(
        socManufacturer = "Qualcomm",
        socModel = "SM8750",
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
        vulkanProbeOk = true,
    )

    @Test
    fun reasoningParser_splitsCompleteAndStreamingThinkBlocks() {
        val complete = ReasoningParser.split("<think>まず計算します。\n2+2=4</think>\n答えは4です。")
        assertEquals("まず計算します。\n2+2=4", complete.reasoningText)
        assertEquals("答えは4です。", complete.visibleText)
        assertFalse(complete.isThinkingInProgress)

        val streaming = ReasoningParser.split("<think>思考中...")
        assertEquals("思考中...", streaming.reasoningText)
        assertEquals("", streaming.visibleText)
        assertTrue(streaming.isThinkingInProgress)

        val partialOpenTag = ReasoningParser.split("こんにちは<thi")
        assertEquals("こんにちは", partialOpenTag.visibleText)
        assertEquals("", partialOpenTag.reasoningText)

        val partialCloseTag = ReasoningParser.split("<think>確認中</th")
        assertEquals("確認中", partialCloseTag.reasoningText)
        assertTrue(partialCloseTag.isThinkingInProgress)
    }

    @Test
    fun autoSelector_fallsBackGracefullyAcrossSpeculativeAndBackends() {
        val model = ModelAsset(
            id = "fallback-1",
            displayName = "Test Q4_0",
            repoId = "org/test",
            primaryFilePath = "/storage/emulated/0/Download/ExpressLlama/models/org__test/test-Q4_0.gguf",
            totalSizeBytes = 2L * 1024 * 1024 * 1024,
            quantLabel = "Q4_0",
            quantKind = GgufQuantKind.Q4_0,
            hasEmbeddedMtp = true,
            sidecars = listOf(
                SidecarAsset(SidecarKind.DRAFT_DFLASH2, "/p/d2.gguf", "d2.gguf", 200_000_000L),
                SidecarAsset(SidecarKind.DRAFT_DFLASH, "/p/d1.gguf", "d1.gguf", 200_000_000L),
            ),
        )

        val failures = setOf(
            AccelerationFailureRecord("fallback-1", BackendType.HEXAGON_HTP, SpeculativeMode.DRAFT_DFLASH2, "fail"),
            AccelerationFailureRecord("fallback-1", BackendType.HEXAGON_HTP, SpeculativeMode.DRAFT_DFLASH, "fail"),
        )
        val afterSpecFallbacks = AutoAcceleratorSelector.resolve(
            hardware = snapdragon8Elite,
            model = model,
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.SNAPDRAGON,
            failures = failures,
        )
        assertEquals(BackendType.HEXAGON_HTP, afterSpecFallbacks.backend)
        assertEquals("HTP0:0", afterSpecFallbacks.deviceArg)
        assertEquals(SpeculativeMode.DRAFT_MTP, afterSpecFallbacks.speculative)

        val backendFailures = setOf(
            AccelerationFailureRecord("fallback-1", BackendType.HEXAGON_HTP, SpeculativeMode.NONE, "0x80000414"),
        )
        val afterBackendFallback = AutoAcceleratorSelector.resolve(
            hardware = snapdragon8Elite,
            model = model,
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.SNAPDRAGON,
            failures = backendFailures,
        )
        assertEquals(BackendType.OPENCL_ADRENO, afterBackendFallback.backend)
        assertEquals(SpeculativeMode.DRAFT_DFLASH2, afterBackendFallback.speculative)
    }

    @Test
    fun autoSelector_respectsManualOverridesAndLanHost() {
        val model = ModelAsset(
            id = "ov-1",
            displayName = "Test",
            repoId = "org/test",
            primaryFilePath = "/m.gguf",
            totalSizeBytes = 2L * 1024 * 1024 * 1024,
            quantLabel = "Q4_0",
            quantKind = GgufQuantKind.Q4_0,
        )
        val resolved = AutoAcceleratorSelector.resolve(
            hardware = snapdragon8Elite,
            model = model,
            overrides = ModelLaunchOverrides(backend = BackendType.VULKAN, speculative = SpeculativeMode.NONE),
            engineNativeLibDir = "/lib",
            installedVariant = EngineVariant.VULKAN,
            host = "0.0.0.0",
            apiKey = "secret-key",
        )
        assertEquals(BackendType.VULKAN, resolved.backend)
        assertEquals(SpeculativeMode.NONE, resolved.speculative)
        val hostIdx = resolved.cliArgs.indexOf("--host")
        assertEquals("0.0.0.0", resolved.cliArgs[hostIdx + 1])
        assertTrue(resolved.cliArgs.contains("--api-key"))
    }
}
